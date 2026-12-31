package org.tornotron.echno_backend.leave;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Keeps the credit a balance carries in from the previous year, and the expiry of that credit,
 * in line with the ledger and the request rows (issues #1120 and #1121).
 *
 * <p>Before this service the carry was a snapshot taken by {@link LeaveBalanceService} when a
 * year's row was first opened, so a row opened before the previous year closed, or before a late
 * approval or cancellation landed there, kept a stale opening for good (#1121). And nothing read
 * {@code carryForwardExpiryDate}, so carried credit never expired (#1120).
 *
 * <h2>Off by default</h2>
 * Everything here is gated by {@value #ENABLED_PROPERTY}, which defaults to {@code false}. While
 * it is off, {@link #appliesTo} answers false, {@link #reconcile} does nothing and
 * {@link #bookableFrom} returns the stored bookable figure, so the balance service keeps the
 * snapshot taken at initialization and no carried credit expires: exactly the behaviour before
 * this class existed. It stays off until the rules listed below are signed off and a dry run on
 * staging data has been reviewed.
 *
 * <h2>Scope of a reconciliation</h2>
 * <ul>
 *   <li>Current and future cycles reconcile on read. Historical openings settle only when first
 *       initialized or when a preview reaches its first real calculation.</li>
 *   <li>After the accrual service closes the preceding cycle, reconciliation only reads it. Its available figure
 *       is rebuilt in memory from its stored accrual, its request rows and its manual adjustment
 *       debits, with its own carry expiry computed the same way, one level deep: the carry
 *       recorded on that row is taken as it stands rather than walking further back.</li>
 *   <li>Continuous policies use the last recorded balance across gaps. A reset policy carries
 *       zero. Otherwise missing history leaves the existing snapshot unchanged.</li>
 *   <li>The figures are rebuilt, not adjusted in place. {@code carryForwardFromPrevious} is set to
 *       the computed carry and {@code openingBalance} to that carry plus the sum of the EXPIRY rows
 *       on the balance (EXPIRY rows are debits). A forced recalculation therefore repairs an
 *       opening balance that drifted from the ledger. Legacy rows hold {@code opening_balance ==
 *       carry_forward_from_previous} and no EXPIRY rows, so the rebuild leaves them unchanged
 *       unless the carry itself moved.</li>
 *   <li>Each change to the carry or to the expired amount is posted as one CARRY_FORWARD or
 *       EXPIRY row holding the difference, so the ledger explains every movement and a repeated
 *       run posts nothing.</li>
 * </ul>
 *
 * <h2>Only policies with an explicit, within-cycle expiry (#1120)</h2>
 * A zero limit resets the balance. An absent limit and expiry gives an uninterrupted balance
 * without tracking which credits are consumed first. Only a configured expiry uses these rules.
 * <ol>
 *   <li>Carried credit is consumed first: approved leave that starts before the expiry date draws
 *       on the carry before new accrual, so only the part of the carry such leave did not consume
 *       expires, and accrual never does.</li>
 *   <li>The expiry date is the first day the carried credit is unavailable: credit carried with a
 *       three-month expiry is usable through 31 March and gone on 1 April.</li>
 *   <li>A request that starts before the expiry date and ends after it counts in full against
 *       the carry.</li>
 *   <li>Manual adjustment debits do not consume carried credit.</li>
 * </ol>
 *
 * <h2>Expiry cut-off</h2>
 * {@value #EXPIRY_EFFECTIVE_FROM_PROPERTY} (an ISO date, unset by default) grandfathers carry
 * whose expiry date falls before it. Set it to the day the reconciliation is switched on, so
 * enabling it does not expire, months late, credit that employees were shown all year and may
 * already have booked leave against. Startup fails if reconciliation is enabled without this date.
 *
 * <p>The methods run inside the caller's transaction and carry no transaction annotation; the
 * caller must hold the balance row's pessimistic write lock before calling {@link #reconcile}.
 */
@Service
public class LeaveCarryService {

    static final String ENABLED_PROPERTY = "echno.leave.carry-reconciliation.enabled";
    static final String EXPIRY_EFFECTIVE_FROM_PROPERTY =
            "echno.leave.carry-reconciliation.expiry-effective-from";

    private static final List<LeaveStatus> APPROVED = List.of(LeaveStatus.APPROVED);
    private static final List<LeaveStatus> COMMITTED =
            List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING_APPROVAL);

    private final LeaveBalanceRepository balanceRepository;
    private final LeaveTransactionRepository transactionRepository;
    private final LeaveRequestRepository requestRepository;
    private final boolean enabled;
    private final LocalDate expiryEffectiveFrom;
    private final Clock clock;

    @Autowired
    public LeaveCarryService(
            LeaveBalanceRepository balanceRepository,
            LeaveTransactionRepository transactionRepository,
            LeaveRequestRepository requestRepository,
            @Value("${" + ENABLED_PROPERTY + ":false}") boolean enabled,
            @Value("${" + EXPIRY_EFFECTIVE_FROM_PROPERTY + ":}") String expiryEffectiveFrom) {
        this(balanceRepository, transactionRepository, requestRepository, enabled,
                expiryEffectiveFrom == null || expiryEffectiveFrom.isBlank()
                        ? null
                        : LocalDate.parse(expiryEffectiveFrom.trim()),
                Clock.systemDefaultZone());
    }

    /**
     * Test seam: the date decides which years are reconciled and whether carried credit has
     * expired, so tests pin it. Production keeps the JVM zone {@code LocalDate.now()} has always
     * used in the leave module.
     */
    LeaveCarryService(
            LeaveBalanceRepository balanceRepository,
            LeaveTransactionRepository transactionRepository,
            LeaveRequestRepository requestRepository,
            boolean enabled,
            LocalDate expiryEffectiveFrom,
            Clock clock) {
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.requestRepository = requestRepository;
        if (enabled && expiryEffectiveFrom == null) {
            throw new IllegalArgumentException(EXPIRY_EFFECTIVE_FROM_PROPERTY
                    + " is required when " + ENABLED_PROPERTY + " is true");
        }
        this.enabled = enabled;
        this.expiryEffectiveFrom = expiryEffectiveFrom;
        this.clock = clock;
    }

    /** A service that never reconciles, for callers and tests that run with the feature off. */
    static LeaveCarryService disabled() {
        return new LeaveCarryService(null, null, null, false, null, Clock.systemDefaultZone());
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Whether a balance for {@code year} is reconciled here, and so has to be read under its row
     * lock: only while the feature is on, and only for the current or a later year.
     */
    public boolean appliesTo(LeavePolicy policy, int year) {
        return appliesTo(policy, year, today());
    }

    boolean appliesTo(LeavePolicy policy, int year, LocalDate asOf) {
        return enabled && year >= LeaveYear.endingYear(policy, asOf);
    }

    LocalDateTime calculationTime() {
        return LocalDateTime.now(clock);
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * Rebuilds the balance's carry-forward, expiry date, EXPIRY ledger and opening balance, posting
     * a CARRY_FORWARD or EXPIRY row for each difference from what was recorded. Does nothing for a
     * year {@link #appliesTo} excludes. The caller holds the balance row's write lock.
     */
    public void reconcile(LeaveBalance balance) {
        reconcile(balance, today());
    }

    void reconcile(LeaveBalance balance, LocalDate asOf) {
        if (!appliesTo(balance.getLeavePolicy(), balance.getYear(), asOf)) {
            return;
        }
        settleOpening(balance, asOf);
    }

    /** Also used for an uninitialized historical row before its first real calculation. */
    void settleOpening(LeaveBalance balance, LocalDate asOf) {
        if (!enabled) {
            return;
        }
        LeavePolicy policy = balance.getLeavePolicy();
        int year = balance.getYear();

        double recorded = LeaveDays.round(nz(balance.getCarryForwardFromPrevious()));
        double carry = carryInto(balance, asOf).orElse(recorded);
        double alreadyExpired = expiredOnLedger(balance);

        double carryDifference = LeaveDays.round(carry - recorded);
        if (carryDifference != 0.0) {
            post(balance, TransactionType.CARRY_FORWARD, carryDifference, LeaveYear.of(policy, year).start(),
                    recorded == 0.0
                            ? "Carried forward from " + (year - 1)
                            : "Carry-forward from " + (year - 1) + " reconciled with its current balance");
            balance.setCarryForwardFromPrevious(carry);
            balance.setOpeningBalance(LeaveDays.round(carry - alreadyExpired));
        }

        reconcileExpiry(balance, asOf, carry, alreadyExpired);
    }

    /**
     * Calculating a closed cycle that still holds a preview opening marks it settled, and no read
     * repairs it after that, so give it its opening first. An opening already settled stands.
     */
    void settleHistoricalPreview(LeaveBalance balance, LocalDate asOf) {
        LeavePolicy policy = balance.getLeavePolicy();
        int year = balance.getYear();
        LocalDateTime last = balance.getLastCalculatedAt();
        if (enabled && !appliesTo(policy, year, asOf)
                && (last == null || last.toLocalDate().isBefore(LeaveYear.of(policy, year).start()))) {
            settleOpening(balance, asOf);
        }
    }

    // Late decisions can change expiry without reopening a closed cycle's opening grant.
    void afterApproval(LeaveBalance balance, LocalDate asOf) {
        if (!enabled) return;
        if (appliesTo(balance.getLeavePolicy(), balance.getYear(), asOf)) {
            reconcile(balance, asOf);
        } else {
            reconcileExpiry(balance, asOf, nz(balance.getCarryForwardFromPrevious()), expiredOnLedger(balance));
        }
    }

    private void reconcileExpiry(LeaveBalance balance, LocalDate asOf, double carry, double alreadyExpired) {
        LeavePolicy policy = balance.getLeavePolicy();
        int year = balance.getYear();
        LocalDate expiryDate = expiryDate(policy, year, carry);
        balance.setCarryForwardExpiryDate(expiryDate);

        double expired = expiredAmount(balance.getEmployee().getId(), policy.getId(), year, carry, expiryDate, asOf);
        double expiryDifference = LeaveDays.round(expired - alreadyExpired);
        if (expiryDifference != 0.0) {
            post(balance, TransactionType.EXPIRY, -expiryDifference,
                    expiryDate != null ? expiryDate : asOf,
                    expiryDifference > 0
                            ? "Unused carry-forward from " + (year - 1) + " expired"
                            : "Expired carry-forward from " + (year - 1) + " restored after its use changed");
        }

        // Rebuilt, never adjusted by a difference: the EXPIRY rows now sum to -expired, so this is
        // the carry plus the EXPIRY ledger, and a figure that drifted from it is repaired here.
        balance.setOpeningBalance(LeaveDays.round(carry - expired));
        balanceRepository.save(balance);
    }

    /** Use the opening actually reflected in the snapshot, even across midnight. */
    public double bookableFrom(LeaveBalanceDto balance, Long employeeId, Long policyId,
                               LocalDate start, Long excludeRequestId) {
        return capacity(nz(balance.bookable()), employeeId, policyId, balance.year(),
                balance.carryForwardExpiryDate(), nz(balance.carryForwardFromPrevious()),
                nz(balance.openingBalance()), start, excludeRequestId);
    }

    double approvalCapacity(LeaveBalance balance, LeaveRequest request, double heldDays) {
        return capacity(LeaveDays.round(balance.getBookableBalance() + heldDays),
                request.getEmployee().getId(), request.getLeavePolicy().getId(), balance.getYear(),
                balance.getCarryForwardExpiryDate(), nz(balance.getCarryForwardFromPrevious()),
                nz(balance.getOpeningBalance()), request.getStartDate(), request.getId());
    }

    private double capacity(double bookable, Long employeeId, Long policyId, Integer year,
                            LocalDate expiry, double carried, double opening, LocalDate start, Long excludeId) {
        if (!enabled || year == null || expiry == null || !enforced(expiry)) {
            return bookable;
        }
        // Undo only expiry already reflected in this balance. Pending days are already
        // deducted from bookable. A pre-expiry approval restores the credit it consumes.
        double gross = LeaveDays.round(bookable + Math.max(0, carried - opening));
        if (start.isBefore(expiry)) {
            return gross;
        }
        double committed = LeaveDays.round(nz(requestRepository.sumDaysStartingBefore(
                employeeId, policyId, year, expiry, COMMITTED, excludeId)));
        return LeaveDays.round(gross - Math.max(0, LeaveDays.round(carried - committed)));
    }

    /**
     * The carry this year should hold, or empty when there is nothing to reconcile against (the
     * employee joined this year or has no joining date, or the previous year has no row).
     */
    private OptionalDouble carryInto(LeaveBalance balance, LocalDate asOf) {
        return carryInto(balance, asOf, 0, null);
    }

    List<LeaveBalance> lockSuccessors(Long employeeId, Long policyId, int year) {
        if (!enabled) return List.of();
        return balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYearGreaterThanOrderByYearDesc(
                employeeId, policyId, year);
    }

    // Locks are held newest first. Propagate the projected closing credit oldest first.
    void checkSuccessors(List<LeaveBalance> successors, int targetYear, double additionalDays,
                         LocalDate start, LocalDateTime at, LeaveAccrualService accrual) {
        LocalDate asOf = at.toLocalDate();
        Double remaining = null;
        int prior = targetYear;
        for (LeaveBalance next : successors.reversed()) {
            LeavePolicy policy = next.getLeavePolicy();
            int year = next.getYear();
            Double limit = policy.getCarryForwardLimit();
            if (limit != null && limit <= 0) return;
            if (year != prior + 1 && (limit != null || policy.getCarryForwardExpiryMonths() != null)) return;
            if (remaining == null) {
                OptionalDouble projected = carryInto(next, asOf, additionalDays, start);
                if (projected.isEmpty()) return;
                remaining = projected.getAsDouble();
            } else if (limit != null) {
                remaining = Math.min(remaining, LeaveDays.floorToHalf(limit));
            }
            if (year <= LeaveYear.endingYear(policy, asOf) && accrual.needsSettlement(next, asOf)) {
                settleHistoricalPreview(next, asOf);
                accrual.recalculate(next, at);
            }
            double opening = remaining - projectedExpiry(next, remaining, asOf, 0, null);
            remaining = LeaveDays.round(opening + nz(next.getAccrued()) - nz(next.getUsed()) - nz(next.getPending()));
            if (remaining < 0) {
                throw new InvalidRequestException("Leave already booked in the following cycle requires this carry-forward");
            }
            prior = year;
        }
    }

    private double projectedExpiry(LeaveBalance row, double carry, LocalDate asOf, double delta, LocalDate start) {
        LocalDate expiry = expiryDate(row.getLeavePolicy(), row.getYear(), carry);
        if (expiry == null || asOf.isBefore(expiry) || !enforced(expiry)) return 0;
        double committed = nz(requestRepository.sumDaysStartingBefore(row.getEmployee().getId(),
                row.getLeavePolicy().getId(), row.getYear(), expiry, COMMITTED, null));
        if (start != null && start.isBefore(expiry)) committed += delta;
        return LeaveDays.round(Math.max(0, carry - committed));
    }

    private OptionalDouble carryInto(LeaveBalance balance, LocalDate asOf, double additionalDays, LocalDate start) {
        Employee employee = balance.getEmployee();
        LeavePolicy policy = balance.getLeavePolicy();
        LocalDateTime joiningDate = employee.getJoiningDate();
        int year = balance.getYear();
        // Zero carry is a reset, even for a legacy snapshot whose predecessor is absent.
        if (policy.getCarryForwardLimit() != null && policy.getCarryForwardLimit() <= 0) {
            return OptionalDouble.of(0);
        }
        if (joiningDate == null || year <= LeaveYear.endingYear(policy, joiningDate.toLocalDate())) {
            return OptionalDouble.empty();
        }
        Optional<LeaveBalance> previousRow = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                employee.getId(), policy.getId(), year - 1);
        // Unused continuous credit survives a cycle with no balance row. Do not invent
        // monthly credits for the gap or import a balance from before this employment.
        if (previousRow.isEmpty() && policy.getCarryForwardLimit() == null
                && policy.getCarryForwardExpiryMonths() == null) {
            previousRow = balanceRepository.findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
                    employee.getId(), policy.getId(), year)
                    .filter(row -> row.getYear() >= LeaveYear.endingYear(policy, joiningDate.toLocalDate()));
        }
        if (previousRow.isEmpty()) {
            return OptionalDouble.empty();
        }
        double carry = Math.max(0.0, previousAvailable(previousRow.get(), asOf, additionalDays, start) - additionalDays);
        if (policy.getCarryForwardLimit() != null) {
            carry = Math.min(carry, LeaveDays.floorToHalf(policy.getCarryForwardLimit()));
        }
        return OptionalDouble.of(LeaveDays.round(carry));
    }

    /**
     * The previous year's bookable balance, rebuilt read-only: its own carry less what of it
     * expired, plus its stored accrual (which includes adjustment credits), less its approved
     * leave, pending holds, adjustment debits and approved encashments. Nothing on that row is written.
     */
    private double previousAvailable(LeaveBalance previous, LocalDate asOf, double delta, LocalDate start) {
        int year = previous.getYear();
        Long employeeId = previous.getEmployee().getId();
        Long policyId = previous.getLeavePolicy().getId();

        double carry = LeaveDays.round(nz(previous.getCarryForwardFromPrevious()));
        double expired = projectedExpiry(previous, carry, asOf, delta, start);
        double approved = LeaveDays.round(nz(requestRepository.sumApprovedDaysByEmployeePolicyYear(
                employeeId, policyId, year)));
        double adjustmentDebits = LeaveDays.round(nz(transactionRepository.sumAdjustmentDebits(previous.getId())));
        // Approved encashments are negative ENCASHMENT rows: days paid out are days used, not carried.
        double encashed = LeaveDays.round(-nz(transactionRepository.sumDaysByBalanceAndType(
                previous.getId(), TransactionType.ENCASHMENT)));

        double pending = nz(requestRepository.sumPendingDaysByEmployeePolicyYear(employeeId, policyId, year));
        return LeaveDays.round(carry - expired + nz(previous.getAccrued()) - approved - pending - adjustmentDebits
                - encashed);
    }

    /** First day the carried credit is unavailable, or null when nothing is carried or it never expires. */
    static LocalDate expiryDate(LeavePolicy policy, int year, double carry) {
        if (carry <= 0.0 || policy.getCarryForwardExpiryMonths() == null
                || policy.getCarryForwardExpiryMonths() >= 12 || policy.getCarryForwardExpiryMonths() < 0) {
            return null;
        }
        return LeaveYear.of(policy, year).start().plusMonths(policy.getCarryForwardExpiryMonths());
    }

    /**
     * How much of {@code carry} has expired by today under rules 1 to 4: nothing before the expiry
     * date, nothing when the expiry date falls outside the year or before the cut-off, and
     * otherwise the carry less the approved leave in the year that starts before the expiry date.
     */
    private double expiredAmount(Long employeeId, Long policyId, int year, double carry, LocalDate expiryDate, LocalDate asOf) {
        if (carry <= 0.0 || expiryDate == null
                || asOf.isBefore(expiryDate) || !enforced(expiryDate)) {
            return 0.0;
        }
        double usedBeforeExpiry = LeaveDays.round(nz(requestRepository.sumDaysStartingBefore(
                employeeId, policyId, year, expiryDate, APPROVED, null)));
        return LeaveDays.round(Math.max(0.0, carry - usedBeforeExpiry));
    }

    private boolean enforced(LocalDate expiryDate) {
        return enabled && !expiryDate.isBefore(expiryEffectiveFrom);
    }

    /** EXPIRY rows are debits, so the expired total is their negated sum. */
    private double expiredOnLedger(LeaveBalance balance) {
        if (balance.getId() == null) {
            return 0.0;
        }
        return LeaveDays.round(-LeaveDays.round(nz(
                transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.EXPIRY))));
    }

    private void post(LeaveBalance balance, TransactionType type, double days, LocalDate date, String description) {
        double balanceBefore = balance.getAvailableBalance();

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(balance.getEmployee());
        transaction.setOrganization(balance.getEmployee().getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(type);
        transaction.setDays(days);
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(LeaveDays.round(balanceBefore + days));
        transaction.setTransactionDate(date);
        transaction.setReferenceYear(balance.getYear());
        transaction.setDescription(description);

        transactionRepository.save(transaction);
    }

    private static double nz(Double value) {
        return value == null ? 0.0 : value;
    }
}
