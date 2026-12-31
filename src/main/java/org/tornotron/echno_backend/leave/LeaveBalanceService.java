package org.tornotron.echno_backend.leave;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.springframework.validation.annotation.Validated;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceAdjustmentDto;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceSummaryDto;
import org.tornotron.echno_backend.leave.dto.LeaveTransactionDto;
import org.tornotron.echno_backend.leave.enums.TransactionType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Reads, initializes, and adjusts employee leave balances, and exposes the transaction ledger.
 *
 * <p>Lazily creates a balance row on first access (applying prior-year carry-forward within the
 * policy limit) and recomputes accrual daily for the current year. Manual adjustments lock the
 * balance row so concurrent read-modify-write cannot lose updates or overdraw, and every
 * adjustment writes a {@link LeaveTransaction} for audit.
 */
@Service
@Validated
public class LeaveBalanceService {

    private final LeaveBalanceRepository balanceRepository;
    private final LeavePolicyRepository policyRepository;
    private final LeaveTransactionRepository transactionRepository;
    private final EmployeeRepository employeeRepository;
    private final LeaveTransactionMapper leaveTransactionMapper;
    private final LeaveBalanceMapper leaveBalanceMapper;
    private final LeaveAccrualService leaveAccrualService;
    private final LeaveCarryService leaveCarryService;
    private final TransactionRetryTemplate retryTemplate;

    public LeaveBalanceService(
            LeaveBalanceRepository balanceRepository,
            LeavePolicyRepository policyRepository,
            LeaveTransactionRepository transactionRepository,
            EmployeeRepository employeeRepository,
            LeaveTransactionMapper leaveTransactionMapper,
            LeaveBalanceMapper leaveBalanceMapper,
            LeaveAccrualService leaveAccrualService,
            LeaveCarryService leaveCarryService,
            TransactionRetryTemplate retryTemplate) {
        this.balanceRepository = balanceRepository;
        this.policyRepository = policyRepository;
        this.transactionRepository = transactionRepository;
        this.employeeRepository = employeeRepository;
        this.leaveTransactionMapper = leaveTransactionMapper;
        this.leaveBalanceMapper = leaveBalanceMapper;
        this.leaveAccrualService = leaveAccrualService;
        this.leaveCarryService = leaveCarryService;
        this.retryTemplate = retryTemplate;
    }

    /**
     * Returns the balance for an employee, policy, and year, creating and recalculating it as needed.
     *
     * <p>Years before the employee joined return a transient zero balance with no row persisted.
     * Otherwise a missing row is initialized, and accrual is recomputed daily for the current year.
     *
     * @param employeeId The employee's ID.
     * @param policyId The leave policy's ID.
     * @param year The leave cycle ending year of the balance.
     * @return The current balance.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     */
    public LeaveBalanceDto getOrCalculateBalance(Long employeeId, Long policyId, Integer year) {
        return retryTemplate.execute("LeaveBalanceService.getOrCalculateBalance",
                () -> loadBalance(employeeId, policyId, year, leaveAccrualService.calculationTime()));
    }

    private LeaveBalanceDto loadBalance(Long employeeId, Long policyId, Integer year, LocalDateTime startedAt) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(policyId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + policyId + " was not found in this organization"));

        // The list endpoints filter by the policy's "Applies To" and service rule; asking for one
        // policy by id used to bypass both and materialize a balance the employee can never draw
        // on. The same rule now answers here, so a maternity balance is never opened for a male
        // employee and the apply flow, which reads the balance through this, refuses too.
        LeavePolicyEligibility.require(employee, policy, startedAt);
        year = resolveYear(policy, year, startedAt);

        if (isBeforeJoiningYear(employee, policy, year)) {
            return leaveBalanceMapper.toDto(zeroBalance(employee, policy, year));
        }

        LeaveBalance balance = openBalance(employee, policy, year, startedAt);

        if (leaveAccrualService.needsRecalculation(balance, startedAt.toLocalDate())) {
            leaveAccrualService.recalculate(balance, startedAt);
        }

        return leaveBalanceMapper.toDto(balance);
    }

    /**
     * Returns balances for every leave policy applicable to an employee in a given year.
     *
     * <p>Applicability is filtered by the employee's gender and service months, so only policies
     * the employee is eligible for are returned.
     *
     * @param employeeId The employee's ID.
     * @param year The leave cycle ending year of the balances.
     * @return One balance per applicable policy.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public List<LeaveBalanceDto> getAllBalancesForEmployee(Long employeeId, Integer year) {
        return retryTemplate.execute("LeaveBalanceService.getAllBalancesForEmployee",
                () -> loadBalances(employeeId, year, leaveAccrualService.calculationTime()));
    }

    private List<LeaveBalanceDto> loadBalances(Long employeeId, Integer year, LocalDateTime startedAt) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee, startedAt.toLocalDate()));

        return policies.stream()
                .map(policy -> loadBalance(employeeId, policy.getId(), year, startedAt))
                .collect(Collectors.toList());
    }

    /**
     * Builds a summary of an employee's balances for a year across all applicable policies.
     *
     * <p>Initializes and recalculates each policy's balance (pre-joining years contribute a
     * transient zero balance) and rolls the results into organization-wide totals for available,
     * used, and pending days.
     *
     * @param employeeId The employee's ID.
     * @param year The leave cycle ending year to summarize.
     * @return The per-policy balances and their totals.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public LeaveBalanceSummaryDto getBalanceSummary(Long employeeId, Integer year) {
        return retryTemplate.execute("LeaveBalanceService.getBalanceSummary",
                () -> loadSummary(employeeId, year, leaveAccrualService.calculationTime()));
    }

    private LeaveBalanceSummaryDto loadSummary(Long employeeId, Integer year, LocalDateTime startedAt) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        // Get applicable policies and ensure balances are initialized
        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee, startedAt.toLocalDate()));

        // Initialize balances for all applicable policies (creates if not exists).
        // Pre-joining years return a transient zero balance — no row is persisted.
        List<LeaveBalance> balances = policies.stream()
                .map(policy -> {
                    int cycle = resolveYear(policy, year, startedAt);
                    if (isBeforeJoiningYear(employee, policy, cycle)) {
                        return zeroBalance(employee, policy, cycle);
                    }
                    LeaveBalance balance = openBalance(employee, policy, cycle, startedAt);

                    if (leaveAccrualService.needsRecalculation(balance, startedAt.toLocalDate())) {
                        leaveAccrualService.recalculate(balance, startedAt);
                    }
                    return balance;
                })
                .collect(java.util.stream.Collectors.toList());

        // A current summary may span several ending years. Each row identifies its own cycle.
        // Totals are rounded again after the sum: adding several rounded figures can still land on a
        // value the double type cannot hold exactly, and these go straight to a screen.
        return new LeaveBalanceSummaryDto(
                employeeId,
                employee.getEmployeeName(),
                year != null ? year : startedAt.toLocalDate().getYear(),
                balances.stream().map(leaveBalanceMapper::toDto).collect(Collectors.toList()),
                LeaveDays.round(balances.stream().mapToDouble(LeaveBalance::getAvailableBalance).sum()),
                LeaveDays.round(balances.stream().mapToDouble(LeaveBalance::getUsed).sum()),
                LeaveDays.round(balances.stream().mapToDouble(LeaveBalance::getPending).sum()));
    }

    /**
     * Forces a recalculation of accrual for one balance, initializing the row first if absent.
     *
     * @param employeeId The employee's ID.
     * @param policyId The leave policy's ID.
     * @param year The leave cycle ending year of the balance.
     * @return The recalculated balance.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     */
    public LeaveBalanceDto recalculateBalance(Long employeeId, Long policyId, Integer year) {
        return retryTemplate.execute("LeaveBalanceService.recalculateBalance",
                () -> rebuildBalance(employeeId, policyId, year, leaveAccrualService.calculationTime()));
    }

    private LeaveBalanceDto rebuildBalance(Long employeeId, Long policyId, Integer year, LocalDateTime startedAt) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(policyId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + policyId + " was not found in this organization"));

        year = resolveYear(policy, year, startedAt);
        if (isBeforeJoiningYear(employee, policy, year)) {
            return leaveBalanceMapper.toDto(zeroBalance(employee, policy, year));
        }
        LeaveBalance balance = openBalance(employee, policy, year, startedAt);

        leaveAccrualService.recalculate(balance, startedAt);
        return leaveBalanceMapper.toDto(balance);
    }

    /**
     * Forces a rebuild of every balance the employee holds under an applicable policy for a year.
     *
     * <p>The difference from {@link #getAllBalancesForEmployee} is the guard, not the work. That
     * method recomputes a balance once per day in the current year,
     * which keeps a read cheap; this one recomputes unconditionally, because a caller reaching for
     * a recalculation believes the stored figures are wrong and that is the case the guard skips.
     *
     * <p>What the rebuild reaches: {@code used} and {@code pending} are recomputed from the leave
     * requests themselves, the manual adjustments are folded back in from the ledger, and any
     * monthly accrual the balance is missing is posted. Existing credits are preserved unless
     * current-year repair is enabled. A closed year is never corrected retroactively.
     *
     * <p>Years before the employee joined return transient zero balances and persist nothing, the
     * same way the read path treats them. Forcing a rebuild must not be the one route that creates
     * rows for years the employee was not employed in.
     *
     * @param employeeId The employee's ID.
     * @param year The leave cycle ending year of the balances.
     * @return One rebuilt balance per applicable policy.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public List<LeaveBalanceDto> recalculateBalances(Long employeeId, Integer year) {
        return retryTemplate.execute("LeaveBalanceService.recalculateBalances",
                () -> rebuildBalances(employeeId, year, leaveAccrualService.calculationTime()));
    }

    private List<LeaveBalanceDto> rebuildBalances(Long employeeId, Integer year, LocalDateTime startedAt) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee, startedAt.toLocalDate()));

        return policies.stream()
                .map(policy -> rebuildBalance(employeeId, policy.getId(), year, startedAt))
                .collect(Collectors.toList());
    }

    /**
     * Applies a manual balance adjustment for the current year and records it in the ledger.
     *
     * <p>Locks the balance row so concurrent adjustments serialize. A positive day count increases
     * accrued days; a negative count increases used days. The change is captured as an
     * {@link LeaveTransaction} with the before and after balances and the supplied reason.
     *
     * @param dto The employee, policy, signed day count, reason, and adjusting user.
     * @return The recorded adjustment transaction.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     * @throws InvalidRequestException if carry reconciliation is on and a debit would take credit
     *     that leave in a later cycle has already booked.
     */
    @Transactional
    public LeaveTransactionDto adjustBalance(LeaveBalanceAdjustmentDto dto) {
        LeaveDays.requireHalfDayStep(dto.days(), "days");

        Employee employee = employeeRepository.findByIdAndOrganizationId(dto.employeeId(),TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + dto.employeeId() + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(dto.leavePolicyId(),TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + dto.leavePolicyId() + " was not found in this organization"));

        LocalDateTime startedAt = leaveAccrualService.calculationTime();
        int year = LeaveYear.endingYear(policy, startedAt.toLocalDate());
        // A debit can take credit a later cycle has already booked. Lock those rows first,
        // newest first like every other path.
        List<LeaveBalance> successors = dto.days() < 0
                ? lockSuccessors(employee.getId(), policy.getId(), year) : List.of();
        // Lock the balance row so concurrent adjustments serialize (read-modify-write
        // on accrued/used would otherwise lose updates and could overdraw).
        LeaveBalance balance = openBalance(employee, policy, year, startedAt);

        if (!successors.isEmpty()) {
            if (leaveAccrualService.needsRecalculation(balance, startedAt.toLocalDate())) {
                leaveAccrualService.recalculate(balance, startedAt);
            }
            // No start date: a debit never consumes carried credit before it expires.
            leaveCarryService.checkSuccessors(successors, year, Math.abs(dto.days()), null,
                    startedAt, leaveAccrualService);
        }

        double balanceBefore = balance.getAvailableBalance();
        double balanceAfter = LeaveDays.round(balanceBefore + dto.days());

        if (dto.days() > 0) {
            balance.setAccrued(LeaveDays.round(balance.getAccrued() + dto.days()));
        } else {
            balance.setUsed(LeaveDays.round(balance.getUsed() + Math.abs(dto.days())));
        }

        balance = balanceRepository.save(balance);

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(employee);
        transaction.setOrganization(employee.getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ADJUSTMENT);
        transaction.setDays(dto.days());
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(balanceAfter);
        transaction.setTransactionDate(startedAt.toLocalDate());
        transaction.setDescription(dto.reason());
        transaction.setCreatedById(dto.adjustedById());

        LeaveTransaction saved = transactionRepository.save(transaction);
        return leaveTransactionMapper.toDto(saved);
    }

    /**
     * Takes approved encashment days off the employee's current balance under the policy and
     * records them on the ledger as one ENCASHMENT row. Locks the balance like
     * {@link #adjustBalance}, and refuses when the days are more than the employee can still draw
     * on, that is the available balance less the days held by pending leave requests.
     *
     * <p>Runs in the caller's transaction, so the approval that calls it and the debit commit or
     * roll back together.
     *
     * @return The ENCASHMENT ledger row.
     * @throws InvalidRequestException if the balance cannot cover the days.
     */
    @Transactional
    public LeaveTransaction encash(Employee employee, LeavePolicy policy, double days, String description, Long actorId) {
        LocalDateTime startedAt = leaveAccrualService.calculationTime();
        int year = LeaveYear.endingYear(policy, startedAt.toLocalDate());
        List<LeaveBalance> successors = lockSuccessors(employee.getId(), policy.getId(), year);
        LeaveBalance balance = openBalance(employee, policy, year, startedAt);
        leaveAccrualService.recalculate(balance, startedAt);
        if (!successors.isEmpty()) {
            leaveCarryService.checkSuccessors(successors, year, days, null, startedAt, leaveAccrualService);
        }

        double bookable = balance.getBookableBalance();
        if (days > bookable) {
            throw new InvalidRequestException("Cannot encash " + LeaveEncashmentService.days(days)
                    + " days: the employee can draw on " + LeaveEncashmentService.days(bookable) + " days of "
                    + policy.getLeaveTypeName() + " now");
        }
        double balanceBefore = balance.getAvailableBalance();
        balance.setUsed(LeaveDays.round(balance.getUsed() + days));
        balance = balanceRepository.save(balance);

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(employee);
        transaction.setOrganization(employee.getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ENCASHMENT);
        transaction.setDays(-days);
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(LeaveDays.round(balanceBefore - days));
        transaction.setTransactionDate(startedAt.toLocalDate());
        transaction.setDescription(description);
        transaction.setCreatedById(actorId);
        return transactionRepository.save(transaction);
    }

    /**
     * Lists an employee's leave ledger entries, newest first.
     *
     * @param employeeId The employee's ID.
     * @return The transaction history.
     */
    @Transactional(readOnly = true)
    public List<LeaveTransactionDto> getTransactionHistory(Long employeeId) {
        return transactionRepository.findByEmployeeIdOrderByCreatedAtDesc(employeeId)
                .stream()
                .map(leaveTransactionMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Lists the ledger entries tied to a single balance, newest first.
     *
     * @param balanceId The leave balance's ID.
     * @return The transactions for that balance.
     */
    @Transactional(readOnly = true)
    public List<LeaveTransactionDto> getTransactionsByBalance(Long balanceId) {
        return transactionRepository.findByLeaveBalanceIdOrderByCreatedAtDesc(balanceId)
                .stream()
                .map(leaveTransactionMapper::toDto)
                .collect(Collectors.toList());
    }

    private int resolveYear(LeavePolicy policy, Integer year, LocalDateTime startedAt) {
        return year == null ? LeaveYear.endingYear(policy, startedAt.toLocalDate()) : year;
    }

    private boolean isBeforeJoiningYear(Employee employee, LeavePolicy policy, Integer year) {
        LocalDateTime joining = employee.getJoiningDate();
        return joining != null && year < LeaveYear.endingYear(policy, joining.toLocalDate());
    }

    private LeaveBalance zeroBalance(Employee employee, LeavePolicy policy, Integer year) {
        LeaveBalance balance = new LeaveBalance();
        balance.setEmployee(employee);
        balance.setOrganization(employee.getOrganization());
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(0.0);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCarryForwardFromPrevious(0.0);
        return balance;
    }

    /** A new cycle row can already exist from a preview. Settle its opening credit once,
     * after closing the last month of the cycle, before the first calculation in the new year. */
    private LeaveBalance openBalance(Employee employee, LeavePolicy policy, Integer year, LocalDateTime startedAt) {
        boolean reconcile = leaveCarryService.appliesTo(policy, year, startedAt.toLocalDate());
        var existing = balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(
                employee.getId(), policy.getId(), year);
        LeaveBalance balance = existing.orElseGet(() -> {
            balanceRepository.insertIfAbsent(employee.getId(), policy.getId(),
                    employee.getOrganization().getId(), year);
            return balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(
                    employee.getId(), policy.getId(), year).orElseThrow();
        });
        LocalDateTime last = balance.getLastCalculatedAt();
        // An earlier attempt may have waited for a newer calculation to release the lock.
        if (last != null && last.isAfter(startedAt)) {
            return balance;
        }
        boolean preview = last == null || last.toLocalDate().isBefore(LeaveYear.of(policy, year).start());
        int current = LeaveYear.endingYear(policy, startedAt.toLocalDate());
        if (leaveCarryService.isEnabled() && (preview || reconcile)) {
            leaveAccrualService.closeUnfinishedPredecessors(balance, startedAt, leaveCarryService);
            if (preview && !reconcile) {
                // A historical read can create the new nearest predecessor across a gap.
                // Give it its opening before marking its first calculation complete.
                leaveCarryService.settleOpening(balance, startedAt.toLocalDate());
                leaveAccrualService.recalculate(balance, startedAt);
            }
        } else if (existing.isEmpty() || (preview && year == current)) {
            balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(employee.getId(), policy.getId(), year - 1)
                    .ifPresent(previous -> {
                        leaveAccrualService.closePreviousYear(previous, startedAt);
                        if (!reconcile && employee.getJoiningDate() != null
                                && year > LeaveYear.endingYear(policy, employee.getJoiningDate().toLocalDate())) {
                            applyCarry(balance, previous);
                        }
                    });
        }
        if (reconcile) {
            leaveCarryService.reconcile(balance, startedAt.toLocalDate());
        }
        return balance;
    }

    List<LeaveBalance> lockSuccessors(Long employeeId, Long policyId, int year) {
        return leaveCarryService.lockSuccessors(employeeId, policyId, year);
    }

    void checkSuccessors(List<LeaveBalance> rows, int year, double days, LocalDate start) {
        leaveCarryService.checkSuccessors(rows, year, days, start, leaveCarryService.calculationTime(), leaveAccrualService);
    }

    public double bookableFrom(LeaveBalanceDto balance, Long employeeId, Long policyId,
                               LocalDate start, Long excludeRequestId) {
        return leaveCarryService.bookableFrom(balance, employeeId, policyId, start, excludeRequestId);
    }

    /**
     * Keeps the ledger complete when carry reconciliation is switched off after it posted this
     * row's carry. A snapshot that was never reconciled has no CARRY_FORWARD rows and posts none.
     */
    private void recordReconciledCarryChange(LeaveBalance balance, double carry) {
        double recorded = balance.getCarryForwardFromPrevious() == null ? 0.0 : balance.getCarryForwardFromPrevious();
        double difference = LeaveDays.round(carry - recorded);
        if (difference == 0.0 || transactionRepository.findByLeaveBalanceIdOrderByCreatedAtDesc(balance.getId())
                .stream().noneMatch(row -> row.getTransactionType() == TransactionType.CARRY_FORWARD)) {
            return;
        }
        double before = balance.getAvailableBalance();
        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(balance.getEmployee());
        transaction.setOrganization(balance.getEmployee().getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.CARRY_FORWARD);
        transaction.setDays(difference);
        transaction.setBalanceBefore(before);
        transaction.setBalanceAfter(LeaveDays.round(before + difference));
        transaction.setTransactionDate(LeaveYear.of(balance.getLeavePolicy(), balance.getYear()).start());
        transaction.setReferenceYear(balance.getYear());
        transaction.setDescription("Carry-forward from " + (balance.getYear() - 1) + " settled at rollover");
        transactionRepository.save(transaction);
    }

    private void applyCarry(LeaveBalance balance, LeaveBalance previous) {
        LeavePolicy policy = balance.getLeavePolicy();
        double carry = Math.max(0.0, previous.getAvailableBalance());
        if (policy.getCarryForwardLimit() != null) {
            carry = Math.min(carry, policy.getCarryForwardLimit());
        }
        recordReconciledCarryChange(balance, carry);
        balance.setCarryForwardFromPrevious(carry);
        balance.setOpeningBalance(carry);
        balance.setCarryForwardExpiryDate(carry > 0 && policy.getCarryForwardExpiryMonths() != null
                ? LeaveYear.of(policy, balance.getYear()).start().plusMonths(policy.getCarryForwardExpiryMonths())
                : null);
    }

    private int calculateServiceMonths(Employee employee, LocalDate today) {
        LocalDateTime joiningDate = employee.getJoiningDate();
        if (joiningDate == null) {
            return 0;
        }
        return (int) java.time.temporal.ChronoUnit.MONTHS.between(
                joiningDate.toLocalDate(), today);
    }
}
