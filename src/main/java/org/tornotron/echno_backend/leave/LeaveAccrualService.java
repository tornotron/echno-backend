package org.tornotron.echno_backend.leave;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;
import org.tornotron.echno_backend.leave.enums.TransactionType;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;


/**
 * Computes and posts a leave balance's monthly accrual. Given a {@link LeaveBalance},
 * it walks each accrual month from the employee's start month to the current month,
 * derives the monthly accrual (optionally prorated by attendance), records ACCRUAL
 * transactions for closed months not yet accrued (the month in progress is an unposted
 * estimate), and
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

    @org.springframework.beans.factory.annotation.Value("${echno.leave.repair-current-year-accruals:false}")
    private boolean repairCurrentYear;

    @Autowired
    public LeaveAccrualService(
            LeaveBalanceRepository balanceRepository,
            LeaveTransactionRepository transactionRepository,
            LeaveRequestRepository requestRepository,
            AttendanceRepository attendanceRepository) {
        this(balanceRepository, transactionRepository, requestRepository, attendanceRepository,
                Clock.systemDefaultZone());
    }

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

    /** Close only the immediately preceding monthly balance, already locked by the caller.
     * The calculation start date determines which months were closed. Existing monthly
     * credits remain authoritative because repair never applies to a closed year.
     */
    void closePreviousYear(LeaveBalance previous) {
        if (previous.getYear() == today().getYear() - 1
                && previous.getLeavePolicy().getAccrualMethod() != AccrualMethod.IN_FULL_ON_QUALIFYING
                && (previous.getLastCalculatedAt() == null
                    || previous.getLastCalculatedAt().getYear() <= previous.getYear())) {
            recalculate(previous);
        }
    }

    /** Calculate an untouched balance once, then refresh only current-year estimates. */
    public boolean needsRecalculation(LeaveBalance balance) {
        LocalDateTime last = balance.getLastCalculatedAt();
        if (last == null) {
            return true;
        }
        LocalDate now = today();
        return balance.getYear() == now.getYear() && (last.toLocalDate().isBefore(now)
                || balance.getLastCalculationMonth() == null
                || balance.getLastCalculationMonth() < now.getMonthValue());
    }

    /**
     * Recomputes and persists the accrued / used / pending figures for one balance,
     * posting any missing monthly ACCRUAL transactions along the way.
     */
    public void recalculate(LeaveBalance balance) {
        Employee employee = balance.getEmployee();
        LeavePolicy policy = balance.getLeavePolicy();
        Integer year = balance.getYear();

        // A December estimate that finishes in January must still be marked as a December read.
        LocalDateTime startedAt = LocalDateTime.now(clock);
        LocalDate now = startedAt.toLocalDate();
        // The last month this calculation covers. A future year covers none: a preview must not
        // stamp month 12, or every read once that year arrives would take the row as up to date
        // and skip its accrual for the whole year.
        int currentMonth = year < now.getYear() ? 12 : year == now.getYear() ? now.getMonthValue() : 0;
        int startMonth = getStartMonth(employee, year);

        BigDecimal totalAccrued = BigDecimal.ZERO;

        if (policy.getAccrualMethod() == AccrualMethod.IN_FULL_ON_QUALIFYING) {
            if (currentMonth != 0) {
                totalAccrued = BigDecimal.valueOf(reconcileFullEntitlement(
                        balance, employee, policy, year, startMonth, currentMonth));
            }
        } else {
            for (int month = startMonth; month <= currentMonth; month++) {
                totalAccrued = totalAccrued.add(monthlyAccrual(balance, employee, policy, year, month, now));
            }
        }

        if (policy.getAnnualQuota() != null) {
            totalAccrued = totalAccrued.min(BigDecimal.valueOf(policy.getAnnualQuota()));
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

        balance.setAccrued(totalAccrued.add(BigDecimal.valueOf(adjustmentCredits))
                .setScale(LeaveDays.SCALE, RoundingMode.HALF_UP).doubleValue());

        Double usedDays = requestRepository.sumApprovedDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);
        Double pendingDays = requestRepository.sumPendingDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);

        balance.setUsed(LeaveDays.round(LeaveDays.round(usedDays) + adjustmentDebits));
        balance.setPending(LeaveDays.round(pendingDays));
        balance.setLastCalculationMonth(currentMonth);
        balance.setLastCalculatedAt(startedAt);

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
     * <p>Posted credits stand unless current-year repair is enabled. Repair recomputes each
     * closed month from the current policy and remaining attendance because deleting a record
     * leaves no update timestamp. Only the difference between the two rounded figures is posted.
     */
    private BigDecimal monthlyAccrual(LeaveBalance balance, Employee employee, LeavePolicy policy,
                                  Integer year, int month, LocalDate today) {
        LocalDate monthEnd = YearMonth.of(year, month).atEndOfMonth();
        if (!hasAccrualTransaction(balance.getId(), month, year)) {
            if (!monthEnd.isBefore(today)) {
                return BigDecimal.valueOf(calculateMonthlyAccrual(employee, policy, year, month, today));
            }
            double monthlyAccrual = calculateMonthlyAccrual(employee, policy, year, month, today);
            if (monthlyAccrual > 0) {
                createAccrualTransaction(balance, monthlyAccrual, year, month, null);
            }
            return BigDecimal.valueOf(monthlyAccrual);
        }
        List<LeaveTransaction> rows = transactionRepository.findByBalanceAndTypeAndMonthYear(
                balance.getId(), TransactionType.ACCRUAL, month, year);
        BigDecimal posted = rows.stream().map(row -> BigDecimal.valueOf(row.getDays()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!repairCurrentYear || year != today.getYear() || !monthEnd.isBefore(today)) {
            return posted;
        }
        double expected = calculateMonthlyAccrual(employee, policy, year, month, today);
        // Rounding a signed half-cent delta alternates between +0.01 and -0.01.
        // Compare the two reported amounts instead. Keep the original ledger precision.
        BigDecimal difference = BigDecimal.valueOf(expected).setScale(LeaveDays.SCALE, RoundingMode.HALF_UP)
                .subtract(posted.setScale(LeaveDays.SCALE, RoundingMode.HALF_UP));
        if (difference.signum() != 0) {
            createAccrualTransaction(balance, difference.doubleValue(), year, month,
                    "Accrual for " + YearMonth.of(year, month)
                            + " reconciled with its final attendance after the month closed");
        }
        // Subsequent reads sum the ledger, including the rounded correction.
        return posted.add(difference);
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

    private double calculateMonthlyAccrual(Employee employee, LeavePolicy policy, Integer year, Integer month,
                                           LocalDate today) {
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

            return BigDecimal.valueOf(defaultMonthlyAccrual).multiply(BigDecimal.valueOf(effectiveDays))
                    .divide(BigDecimal.valueOf(totalWorkingDays), MathContext.DECIMAL128).doubleValue();

        } catch (RuntimeException e) {
            // A failed attendance query is not evidence that attendance was deleted.
            if (repairCurrentYear && year == today.getYear() && monthEnd.isBefore(today)) {
                throw e;
            }
            // Preserve the existing fallback outside repair.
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
}
