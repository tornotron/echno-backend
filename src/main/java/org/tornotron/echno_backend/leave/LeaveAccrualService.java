package org.tornotron.echno_backend.leave;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;
import org.tornotron.echno_backend.leave.enums.TransactionType;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/**
 * Computes and posts a leave balance's monthly accrual. Given a {@link LeaveBalance},
 * it walks each accrual month from the employee's start month to the current month,
 * derives the monthly accrual (optionally prorated by attendance), records ACCRUAL
 * transactions for closed months not yet accrued (the month in progress is an unposted
 * estimate), reconciles the carry-forward from the previous year and its expiry, and
 * refreshes the balance's accrued / used / pending figures.
 *
 * The refreshed figures are rebuilt from the ledger and the request rows rather than
 * adjusted in place, so they also carry the manual ADJUSTMENT transactions; every
 * figure is rounded through {@link LeaveDays} before it is stored.
 *
 * Extracted from {@link LeaveBalanceService}, which keeps the balance-query and
 * summary responsibilities. The methods here run inside the caller's transaction
 * (they are invoked from {@code @Transactional} balance methods), so they carry no
 * transaction annotation of their own — the managed entity and flush semantics are
 * unchanged from when this logic lived in {@link LeaveBalanceService}.
 */
@Service
public class LeaveAccrualService {

    private final LeaveBalanceRepository balanceRepository;
    private final LeaveTransactionRepository transactionRepository;
    private final LeaveRequestRepository requestRepository;
    private final AttendanceRepository attendanceRepository;
    private final Clock clock;

    @Autowired
    public LeaveAccrualService(
            LeaveBalanceRepository balanceRepository,
            LeaveTransactionRepository transactionRepository,
            LeaveRequestRepository requestRepository,
            AttendanceRepository attendanceRepository) {
        this(balanceRepository, transactionRepository, requestRepository, attendanceRepository,
                Clock.systemDefaultZone());
    }

    /**
     * Test seam: the date decides which months are closed, which month is in progress, whether
     * a year is a future preview and whether carried-forward credit has expired, so tests pin it.
     * Production keeps the JVM zone it has always used; choosing a business timezone is a
     * separate decision.
     */
    LeaveAccrualService(
            LeaveBalanceRepository balanceRepository,
            LeaveTransactionRepository transactionRepository,
            LeaveRequestRepository requestRepository,
            AttendanceRepository attendanceRepository,
            Clock clock) {
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.requestRepository = requestRepository;
        this.attendanceRepository = attendanceRepository;
        this.clock = clock;
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * Whether the stored figures of a balance may be out of date, which is what the read path
     * asks before it pays for a recalculation.
     *
     * <ul>
     *   <li>Never calculated: stale.</li>
     *   <li>A future year: not stale once calculated. Nothing has accrued, and the calculation
     *       marker it carries is zero, so the year is picked up as soon as it starts.</li>
     *   <li>The current year: stale when a month has turned since the last calculation, or when
     *       the last calculation ran in an earlier year. The second clause repairs rows written
     *       before this fix, when a December preview of the next year stamped month 12 and every
     *       later read in that year skipped the recalculation.</li>
     *   <li>A past year: stale until it has been calculated once after the year closed, so the
     *       last month (calculated while still in progress) is finalized from its complete
     *       attendance and the carry-forward into the next year reads final figures.</li>
     * </ul>
     */
    public boolean needsRecalculation(LeaveBalance balance) {
        LocalDateTime last = balance.getLastCalculatedAt();
        if (last == null) {
            return true;
        }
        int year = balance.getYear();
        LocalDate today = today();
        if (year > today.getYear()) {
            return false;
        }
        if (year < today.getYear()) {
            return last.getYear() <= year;
        }
        if (last.getYear() < year) {
            return true;
        }
        Integer lastMonth = balance.getLastCalculationMonth();
        return lastMonth == null || lastMonth < today.getMonthValue();
    }

    /**
     * Recomputes and persists the accrued / used / pending figures for one balance,
     * posting any missing monthly ACCRUAL transactions along the way.
     */
    public void recalculate(LeaveBalance balance) {
        Employee employee = balance.getEmployee();
        LeavePolicy policy = balance.getLeavePolicy();
        Integer year = balance.getYear();

        LocalDate now = today();
        // The last month this calculation covers. A future year covers none: a preview must not
        // stamp month 12, or every read once that year arrives would take the row as up to date
        // and skip its accrual for the whole year.
        int currentMonth = year < now.getYear() ? 12 : year == now.getYear() ? now.getMonthValue() : 0;
        int startMonth = getStartMonth(employee, year);

        reconcileCarryForward(balance);
        reconcileCarryForwardExpiry(balance);

        double totalAccrued = 0.0;

        if (policy.getAccrualMethod() == AccrualMethod.IN_FULL_ON_QUALIFYING) {
            totalAccrued = currentMonth == 0
                    ? 0.0
                    : reconcileFullEntitlement(balance, employee, policy, year, startMonth, currentMonth);
        } else for (int month = startMonth; month <= currentMonth; month++) {
            totalAccrued += monthlyAccrual(balance, employee, policy, year, month, now);
        }

        if (policy.getAnnualQuota() != null) {
            totalAccrued = Math.min(totalAccrued, policy.getAnnualQuota());
        }

        // A manual adjustment is applied straight to accrued or used and recorded as an
        // ADJUSTMENT transaction. Recomputing from the accrual ledger and the request rows
        // alone would drop it, so the same month an adjustment was granted it would silently
        // disappear the next time a new month rolled over. Folding the adjustments back in
        // here keeps them, and matches how adjustBalance applies them: a credit raises
        // accrued, a debit raises used. The annual-quota cap applies to accrual only:
        // a manual grant above the quota is deliberate.
        double adjustmentCredits = LeaveDays.round(
                transactionRepository.sumAdjustmentCredits(balance.getId()));
        double adjustmentDebits = LeaveDays.round(
                transactionRepository.sumAdjustmentDebits(balance.getId()));

        balance.setAccrued(LeaveDays.round(totalAccrued + adjustmentCredits));

        Double usedDays = requestRepository.sumApprovedDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);
        Double pendingDays = requestRepository.sumPendingDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);

        balance.setUsed(LeaveDays.round(LeaveDays.round(usedDays) + adjustmentDebits));
        balance.setPending(LeaveDays.round(pendingDays));
        balance.setLastCalculationMonth(currentMonth);
        balance.setLastCalculatedAt(LocalDateTime.now(clock));

        balanceRepository.save(balance);
    }

    /**
     * The accrual one month contributes to the year's total, posting ledger rows only for a
     * month that has closed.
     *
     * <p>A month still in progress is an estimate: it is computed from the attendance recorded so
     * far and counted in the figures, but nothing is written, so the next calculation computes it
     * again from whatever attendance exists by then. Writing it used to freeze the credit at
     * whatever the first read of the month saw: a read on the 2nd locked in a sliver, and a read
     * before any attendance locked in full credit.
     *
     * <p>A closed month is posted once, from its complete attendance. Rows written for it while it
     * was still in progress (by the earlier behaviour) are reconciled rather than trusted: the
     * difference between the final figure and their sum is posted as one more ACCRUAL row dated
     * after the close, which both corrects the credit and marks the month final. A month that has
     * a row written after its close is revisited only for newer attendance records.
     */
    private double monthlyAccrual(LeaveBalance balance, Employee employee, LeavePolicy policy,
                                  Integer year, int month, LocalDate today) {
        LocalDate monthEnd = YearMonth.of(year, month).atEndOfMonth();
        boolean closed = monthEnd.isBefore(today);
        if (!closed) {
            return calculateMonthlyAccrual(employee, policy, year, month);
        }
        if (!hasAccrualTransaction(balance.getId(), month, year)) {
            double monthlyAccrual = calculateMonthlyAccrual(employee, policy, year, month);
            if (monthlyAccrual > 0) {
                createAccrualTransaction(balance, monthlyAccrual, year, month, null);
            }
            return monthlyAccrual;
        }
        List<LeaveTransaction> rows = transactionRepository.findByBalanceAndTypeAndMonthYear(
                balance.getId(), TransactionType.ACCRUAL, month, year);
        double posted = rows.stream().mapToDouble(LeaveTransaction::getDays).sum();
        if (!requiresCorrection(rows, monthEnd, employee.getId())) {
            return posted;
        }
        double expected = calculateMonthlyAccrual(employee, policy, year, month);
        double difference = LeaveDays.round(expected - posted);
        if (difference != 0.0) {
            createAccrualTransaction(balance, difference, year, month,
                    "Accrual for " + YearMonth.of(year, month)
                            + " reconciled with its final attendance after the month closed");
        }
        return expected;
    }

    /** Preserve finalized credits unless attendance was recorded or updated after posting. */
    private boolean requiresCorrection(List<LeaveTransaction> rows, LocalDate monthEnd, Long employeeId) {
        LocalDateTime posted = rows.stream().map(LeaveTransaction::getCreatedAt)
                .filter(java.util.Objects::nonNull).max(LocalDateTime::compareTo).orElse(null);
        if (posted == null) {
            return false;
        }
        if (!posted.toLocalDate().isAfter(monthEnd)) {
            return true;
        }
        return attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(
                        employeeId, monthEnd.withDayOfMonth(1), monthEnd).stream()
                .anyMatch(record -> (record.getUpdatedAt() != null && record.getUpdatedAt().isAfter(posted))
                        || (record.getCreatedAt() != null && record.getCreatedAt().isAfter(posted)));
    }

    /**
     * Brings the credit carried in from the previous year into line with that year's figures.
     *
     * <p>The carry used to be a snapshot taken when this year's row was first opened, so a row
     * opened before the previous year closed, or before a late approval or correction landed
     * there, kept a stale opening for good. Here it is recomputed on every calculation from the
     * previous year's row: that row is first brought up to date if it has not been calculated
     * since its year closed, its available balance is capped by the policy's carry-forward limit,
     * and any difference from what was carried before is posted as a CARRY_FORWARD row and applied
     * to the opening balance. A second run finds the figures equal and posts nothing.
     *
     * <p>A previous-year row that does not exist is not invented. Materializing one would credit
     * accrual for years that may predate the system, so a missing row leaves the recorded carry as
     * it stands; when the row is later opened, the next calculation here picks it up. Only an
     * employee who joined before this year carries anything, as before.
     */
    void reconcileCarryForward(LeaveBalance balance) {
        Employee employee = balance.getEmployee();
        LeavePolicy policy = balance.getLeavePolicy();
        LocalDateTime joiningDate = employee.getJoiningDate();
        int year = balance.getYear();
        if (joiningDate == null || year <= joiningDate.getYear()) {
            return;
        }
        Optional<LeaveBalance> previousRow = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                employee.getId(), policy.getId(), year - 1);
        if (previousRow.isEmpty() || previousRow.get() == balance) {
            return;
        }
        LeaveBalance previous = previousRow.get();
        if (needsRecalculation(previous)) {
            recalculate(previous);
        }

        double carry = Math.max(0.0, previous.getAvailableBalance());
        if (policy.getCarryForwardLimit() != null) {
            carry = Math.min(carry, policy.getCarryForwardLimit());
        }
        carry = LeaveDays.round(carry);
        double recorded = LeaveDays.round(balance.getCarryForwardFromPrevious());
        double difference = LeaveDays.round(carry - recorded);
        if (difference != 0.0) {
            postTransaction(balance, TransactionType.CARRY_FORWARD, difference, LocalDate.of(year, 1, 1),
                    recorded == 0.0
                            ? "Carried forward from " + (year - 1)
                            : "Carry-forward from " + (year - 1) + " reconciled with its final balance");
            balance.setCarryForwardFromPrevious(carry);
            balance.setOpeningBalance(LeaveDays.round(LeaveDays.round(balance.getOpeningBalance()) + difference));
        }
        balance.setCarryForwardExpiryDate(carry > 0 && policy.getCarryForwardExpiryMonths() != null
                ? LocalDate.of(year, 1, 1).plusMonths(policy.getCarryForwardExpiryMonths())
                : null);
    }

    /**
     * Removes carried-forward credit that was not used before it expired.
     *
     * <p>The expiry date is the first day the carried credit can no longer be spent: credit
     * carried with a three-month expiry is usable through 31 March and gone on 1 April. Carried
     * credit is consumed first, so approved leave in this year that starts before the expiry date
     * draws on it before new accrual; only the part of the carry such leave did not consume
     * expires, and new accrual is never touched. Leave starting on or after the expiry date draws
     * on accrual only.
     *
     * <p>Written as a reconciliation against the EXPIRY rows already posted, so a repeated run posts
     * nothing, and a cancellation (or a late approval) of leave before the expiry date moves the
     * expired figure by a further EXPIRY row instead of being lost. The opening balance carries the
     * effect, so available and bookable balances both drop by the expired credit.
     */
    void reconcileCarryForwardExpiry(LeaveBalance balance) {
        int year = balance.getYear();
        LocalDate expiry = balance.getCarryForwardExpiryDate();
        double carried = LeaveDays.round(balance.getCarryForwardFromPrevious());

        double shouldHaveExpired = 0.0;
        if (expiry != null && expiry.getYear() == year && !today().isBefore(expiry) && carried > 0) {
            double usedBeforeExpiry = LeaveDays.round(requestRepository
                    .sumApprovedDaysByEmployeePolicyYearStartingBefore(
                            balance.getEmployee().getId(), balance.getLeavePolicy().getId(), year, expiry));
            shouldHaveExpired = LeaveDays.round(Math.max(0.0, carried - usedBeforeExpiry));
        }
        // EXPIRY rows are debits, so the expired total is the negated sum.
        double alreadyExpired = LeaveDays.round(-LeaveDays.round(
                transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.EXPIRY)));
        double difference = LeaveDays.round(shouldHaveExpired - alreadyExpired);
        if (difference == 0.0) {
            return;
        }
        postTransaction(balance, TransactionType.EXPIRY, -difference,
                expiry != null ? expiry : today(),
                difference > 0
                        ? "Unused carry-forward from " + (year - 1) + " expired"
                        : "Expired carry-forward from " + (year - 1) + " restored after its use changed");
        balance.setOpeningBalance(LeaveDays.round(LeaveDays.round(balance.getOpeningBalance()) - difference));
    }

    /**
     * Brings the year's accrual ledger to the whole quota under
     * {@link AccrualMethod#IN_FULL_ON_QUALIFYING}, and answers the accrued total.
     *
     * <p>Written as a reconciliation rather than a credit so the method can change on a policy
     * that has already accrued. A balance that was accruing monthly when the policy switched
     * holds ACCRUAL rows adding up to some fraction of the quota; a fresh balance holds none.
     * Either way the ledger should add up to the whole quota once the employee qualifies and to
     * nothing before, so the difference is posted as a single ACCRUAL row referenced to the
     * qualifying month. The next recalculation finds the sum already right and posts nothing,
     * which is what makes the row idempotent. Switching back to MONTHLY is safe for the same
     * reason: the monthly branch counts whatever rows exist and caps the total at the quota.
     *
     * @return The accrued total for the year, before manual adjustments.
     */
    private double reconcileFullEntitlement(LeaveBalance balance, Employee employee, LeavePolicy policy,
                                            Integer year, int startMonth, int currentMonth) {
        Integer qualifyingMonth = qualifyingMonth(employee, policy, year, startMonth, currentMonth);
        double expected = qualifyingMonth == null ? 0.0 : fullQuota(policy);
        double existing = LeaveDays.round(transactionRepository.sumDaysByBalanceAndType(
                balance.getId(), TransactionType.ACCRUAL));
        double difference = LeaveDays.round(expected - existing);
        if (difference != 0.0) {
            createAccrualTransaction(balance, difference, year,
                    qualifyingMonth != null ? qualifyingMonth : Math.max(startMonth, 1), null);
        }
        return expected;
    }

    /**
     * The month of {@code year} in which the whole quota is credited under
     * {@link AccrualMethod#IN_FULL_ON_QUALIFYING}, or null if the employee does not qualify in a
     * month this recalculation covers, or if that month has not started yet.
     *
     * <p>Qualification is the policy's {@code minServiceMonths} counted from the joining date. An
     * employee who qualified in an earlier year, or who has no joining date, qualifies from the
     * balance's first month; one who qualifies later this year is credited in that month; one who
     * qualifies after {@code currentMonth} is credited nothing yet. Written as a month rather than
     * a boolean so the credit is a single ACCRUAL row with a reference month, and the next
     * recalculation finds it and does not credit twice.
     */
    private Integer qualifyingMonth(Employee employee, LeavePolicy policy, Integer year, int startMonth, int currentMonth) {
        LocalDateTime joiningDate = employee.getJoiningDate();
        int minServiceMonths = policy.getMinServiceMonths() == null ? 0 : policy.getMinServiceMonths();
        if (LocalDate.of(year, startMonth, 1).isAfter(today())) {
            return null;
        }
        if (joiningDate == null) {
            return startMonth;
        }
        LocalDate qualifiesOn = joiningDate.toLocalDate().plusMonths(minServiceMonths);
        if (qualifiesOn.getYear() < year) {
            return startMonth;
        }
        if (qualifiesOn.getYear() > year) {
            return null;
        }
        int month = Math.max(qualifiesOn.getMonthValue(), startMonth);
        if (month > currentMonth || LocalDate.of(year, month, 1).isAfter(today())) {
            return null;
        }
        return month;
    }

    private double fullQuota(LeavePolicy policy) {
        return policy.getAnnualQuota() == null ? 0.0 : policy.getAnnualQuota();
    }

    private int getStartMonth(Employee employee, Integer year) {
        LocalDateTime joiningDate = employee.getJoiningDate();

        // If no joining date, assume employee has been here since start of year
        if (joiningDate == null) {
            return 1;
        }

        int joiningYear = joiningDate.getYear();

        // Employee joined before this year - start from January
        if (joiningYear < year) {
            return 1;
        }

        // Employee joins this year - start from their joining month
        if (joiningYear == year) {
            return joiningDate.getMonthValue();
        }

        // Employee joining date is in the future (data issue) - still allow from January
        // This is lenient to handle data entry issues
        return 1;
    }

    private double calculateMonthlyAccrual(Employee employee, LeavePolicy policy, Integer year, Integer month) {
        // Calculate the default monthly accrual
        double defaultMonthlyAccrual;
        if (policy.getAccrualRatePerMonth() != null && policy.getAccrualRatePerMonth() > 0) {
            defaultMonthlyAccrual = policy.getAccrualRatePerMonth();
        } else if (policy.getAnnualQuota() != null && policy.getAnnualQuota() > 0) {
            defaultMonthlyAccrual = policy.getAnnualQuota() / 12.0;
        } else {
            // No valid quota configured - return 0
            return 0.0;
        }

        // For past months or if attendance tracking isn't being used, return full accrual
        LocalDate monthStart = LocalDate.of(year, month, 1);
        LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        LocalDate today = today();

        // If the month hasn't started yet, no accrual
        if (monthStart.isAfter(today)) {
            return 0.0;
        }

        try {
            List<Attendance> records = attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(
                    employee.getId(), monthStart, monthEnd);

            // If no attendance data exists, give full accrual (attendance-based accrual is optional)
            if (records == null || records.isEmpty()) {
                return defaultMonthlyAccrual;
            }

            // Count days with actual attendance records (non-ABSENT status)
            long daysPresent = records.stream()
                    .filter(a -> a.getStatus() == AttendanceStatus.PRESENT ||
                                 a.getStatus() == AttendanceStatus.LATE)
                    .count();

            long halfDays = records.stream()
                    .filter(a -> a.getStatus() == AttendanceStatus.HALF_DAY)
                    .count();

            // Check if there's ANY actual attendance tracking happening
            // If all days are ABSENT, it means attendance isn't being tracked - give full accrual
            long daysWithAttendanceRecords = records.stream()
                    .filter(a -> a.getStatus() != AttendanceStatus.ABSENT)
                    .count();

            if (daysWithAttendanceRecords == 0) {
                // No attendance tracking - give full accrual
                return defaultMonthlyAccrual;
            }

            double effectiveDays = daysPresent + (halfDays * 0.5);

            long totalWorkingDays = calculateWorkingDaysInMonth(year, month);

            if (totalWorkingDays == 0) {
                return defaultMonthlyAccrual;
            }

            double attendanceRatio = effectiveDays / totalWorkingDays;
            return defaultMonthlyAccrual * attendanceRatio;

        } catch (Exception e) {
            // On any error, default to full accrual
            return defaultMonthlyAccrual;
        }
    }

    private long calculateWorkingDaysInMonth(int year, int month) {
        YearMonth yearMonth = YearMonth.of(year, month);
        long workingDays = 0;

        for (int day = 1; day <= yearMonth.lengthOfMonth(); day++) {
            LocalDate date = LocalDate.of(year, month, day);
            DayOfWeek dayOfWeek = date.getDayOfWeek();
            if (dayOfWeek != DayOfWeek.SATURDAY && dayOfWeek != DayOfWeek.SUNDAY) {
                workingDays++;
            }
        }

        return workingDays;
    }

    private boolean hasAccrualTransaction(Long balanceId, Integer month, Integer year) {
        return transactionRepository.existsByLeaveBalanceIdAndTransactionTypeAndReferenceMonthAndReferenceYear(
                balanceId, TransactionType.ACCRUAL, month, year);
    }

    private void createAccrualTransaction(LeaveBalance balance, double days, Integer year, Integer month,
                                          String description) {
        double balanceBefore = balance.getOpeningBalance() + balance.getAccrued();

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(balance.getEmployee());
        transaction.setOrganization(balance.getEmployee().getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ACCRUAL);
        transaction.setDays(days);
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(balanceBefore + days);
        transaction.setTransactionDate(LocalDate.of(year, month, 1));
        transaction.setReferenceMonth(month);
        transaction.setReferenceYear(year);
        transaction.setDescription(description != null
                ? description
                : balance.getLeavePolicy().getAccrualMethod() == AccrualMethod.IN_FULL_ON_QUALIFYING
                        ? "Full entitlement credited for " + YearMonth.of(year, month)
                        : "Monthly accrual for " + YearMonth.of(year, month));

        transactionRepository.save(transaction);
    }

    /** Posts a CARRY_FORWARD or EXPIRY row against the balance's available figure. */
    private void postTransaction(LeaveBalance balance, TransactionType type, double days,
                                 LocalDate date, String description) {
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
}
