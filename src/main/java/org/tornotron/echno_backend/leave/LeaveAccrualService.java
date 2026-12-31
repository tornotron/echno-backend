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

    /** Lock newest first. Settle only unfinished cycles, oldest first, without creating gaps. */
    void closeUnfinishedPredecessors(LeaveBalance balance, LocalDateTime startedAt, LeaveCarryService leaveCarryService) {
        LeavePolicy policy = balance.getLeavePolicy();
        Long employeeId = balance.getEmployee().getId();
        int year = balance.getYear();
        var unfinished = new java.util.ArrayDeque<LeaveBalance>();
        while (true) {
            var previous = balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(
                    employeeId, policy.getId(), year - 1);
            if (previous.isEmpty() && policy.getCarryForwardLimit() == null
                    && policy.getCarryForwardExpiryMonths() == null) {
                previous = balanceRepository.findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
                        employeeId, policy.getId(), year).flatMap(row ->
                        balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(
                                employeeId, policy.getId(), row.getYear()));
            }
            if (previous.isEmpty()) {
                break;
            }
            LeaveBalance row = previous.get();
            year = row.getYear();
            LocalDateTime last = row.getLastCalculatedAt();
            if (last != null && !last.toLocalDate().isBefore(LeaveYear.of(policy, year).start())) {
                // A current or future predecessor's carry can be stale. Reconcile it before this
                // cycle reads its closing credit, or the result depends on which year is read first.
                leaveCarryService.reconcile(row, startedAt.toLocalDate());
                if (last.toLocalDate().isBefore(LeaveYear.of(policy, year + 1).start())) {
                    recalculate(row, startedAt);
                }
                break;
            }
            unfinished.push(row);
        }
        for (LeaveBalance row : unfinished) {
            leaveCarryService.settleOpening(row, startedAt.toLocalDate());
            recalculate(row, startedAt);
        }
    }

    LocalDateTime calculationTime() {
        return LocalDateTime.now(clock);
    }

    /** Close only the immediately preceding monthly balance, already locked by the caller.
     * The calculation start date determines which months were closed. Existing monthly
     * credits remain authoritative because repair never applies to a closed year.
     */
    void closePreviousYear(LeaveBalance previous, LocalDateTime startedAt) {
        if (previous.getYear() == LeaveYear.endingYear(previous.getLeavePolicy(), startedAt.toLocalDate()) - 1
                && previous.getLeavePolicy().getAccrualMethod() != AccrualMethod.IN_FULL_ON_QUALIFYING
                && (previous.getLastCalculatedAt() == null
                    || previous.getLastCalculatedAt().toLocalDate().isBefore(LeaveYear.of(
                            previous.getLeavePolicy(), previous.getYear() + 1).start()))) {
            recalculate(previous, startedAt);
        }
    }

    boolean needsSettlement(LeaveBalance row, LocalDate today) {
        if (row.getYear() < LeaveYear.endingYear(row.getLeavePolicy(), today)) {
            return row.getLastCalculatedAt() == null || row.getLastCalculatedAt().toLocalDate()
                    .isBefore(LeaveYear.of(row.getLeavePolicy(), row.getYear() + 1).start());
        }
        return needsRecalculation(row, today);
    }

    /** Calculate an untouched balance once, then refresh only current-year estimates. */
    boolean needsRecalculation(LeaveBalance balance, LocalDate now) {
        LocalDateTime last = balance.getLastCalculatedAt();
        if (last == null) {
            return true;
        }
        return balance.getYear() == LeaveYear.endingYear(balance.getLeavePolicy(), now) && (last.toLocalDate().isBefore(now)
                || balance.getLastCalculationMonth() == null
                || balance.getLastCalculationMonth() < LeaveYear.of(balance.getLeavePolicy(), balance.getYear()).elapsed(now));
    }

    /**
     * Recomputes and persists the accrued / used / pending figures for one balance,
     * posting any missing monthly ACCRUAL transactions along the way.
     */
    public void recalculate(LeaveBalance balance) {
        recalculate(balance, calculationTime());
    }

    void recalculate(LeaveBalance balance, LocalDateTime startedAt) {
        if (balance.getLastCalculatedAt() != null && balance.getLastCalculatedAt().isAfter(startedAt)) {
            return;
        }
        Employee employee = balance.getEmployee();
        LeavePolicy policy = balance.getLeavePolicy();
        Integer year = balance.getYear();

        // A December estimate that finishes in January must still be marked as a December read.
        LocalDate now = startedAt.toLocalDate();
        // The last month this calculation covers. A future year covers none: a preview must not
        // stamp month 12, or every read once that year arrives would take the row as up to date
        // and skip its accrual for the whole year.
        LeaveYear cycle = LeaveYear.of(policy, year);
        int currentMonth = cycle.elapsed(now);
        int startMonth = employee.getJoiningDate() == null ? 1
                : Math.max(1, cycle.elapsed(employee.getJoiningDate().toLocalDate()));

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

        Double usedDays = requestRepository.sumApprovedDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);
        Double pendingDays = requestRepository.sumPendingDaysByEmployeePolicyYear(
                employee.getId(), policy.getId(), year);

        // A displayed estimate has no ledger row. Start from actual postings, including
        // adjustments and approved deductions, then advance only when a row is written.
        Double posted = transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.ACCRUAL);
        double existing = posted == null ? 0.0 : posted;
        // Approved encashments are ENCASHMENT rows with a negative day count; they are days used.
        Double encashed = transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.ENCASHMENT);
        double encashedDays = encashed == null ? 0.0 : -encashed;
        double used = LeaveDays.round(LeaveDays.round(usedDays) + adjustmentDebits + encashedDays);
        PostedBalance history = new PostedBalance(balance.getOpeningBalance(), existing,
                adjustmentCredits, used, policy.getAnnualQuota());
        BigDecimal totalAccrued = BigDecimal.ZERO;

        if (policy.getAccrualMethod() == AccrualMethod.IN_FULL_ON_QUALIFYING) {
            if (currentMonth != 0) {
                totalAccrued = BigDecimal.valueOf(reconcileFullEntitlement(
                        balance, employee, policy, year, startMonth, currentMonth, existing, history));
            }
        } else {
            LocalDate daysWorkedFrom = policy.getDaysWorkedAccrualFrom() == null ? null
                    : policy.getDaysWorkedAccrualFrom().withDayOfMonth(1);
            for (int month = startMonth; month <= currentMonth; month++) {
                LocalDate date = cycle.month(month);
                if (daysWorkedFrom != null && !date.withDayOfMonth(1).isBefore(daysWorkedFrom)) {
                    // Accrued by days worked: EarnedLeaveAccrualService posts the month once it
                    // closes. Count what it posted; never post, estimate or repair it here.
                    totalAccrued = totalAccrued.add(postedAccrual(balance.getId(), date.getYear(), date.getMonthValue()));
                    continue;
                }
                totalAccrued = totalAccrued.add(monthlyAccrual(balance, employee, policy,
                        date.getYear(), date.getMonthValue(), now, history));
            }
        }

        if (policy.getAnnualQuota() != null) {
            totalAccrued = totalAccrued.min(BigDecimal.valueOf(policy.getAnnualQuota()));
        }

        balance.setAccrued(totalAccrued.add(BigDecimal.valueOf(adjustmentCredits))
                .setScale(LeaveDays.SCALE, RoundingMode.HALF_UP).doubleValue());

        balance.setUsed(used);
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
                                  Integer year, int month, LocalDate today, PostedBalance history) {
        LocalDate monthEnd = YearMonth.of(year, month).atEndOfMonth();
        if (!hasAccrualTransaction(balance.getId(), month, year)) {
            if (!monthEnd.isBefore(today)) {
                return calculateMonthlyAccrual(employee, policy, year, month, today);
            }
            BigDecimal monthlyAccrual = calculateMonthlyAccrual(employee, policy, year, month, today);
            if (monthlyAccrual.signum() > 0) {
                createAccrualTransaction(balance, history, monthlyAccrual.doubleValue(), year, month, null);
            }
            return BigDecimal.valueOf(monthlyAccrual.doubleValue());
        }
        List<LeaveTransaction> rows = transactionRepository.findByBalanceAndTypeAndMonthYear(
                balance.getId(), TransactionType.ACCRUAL, month, year);
        BigDecimal posted = rows.stream().map(row -> BigDecimal.valueOf(row.getDays()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!repairCurrentYear || balance.getYear() != LeaveYear.endingYear(policy, today) || !monthEnd.isBefore(today)) {
            return posted;
        }
        BigDecimal expected = calculateMonthlyAccrual(employee, policy, year, month, today);
        // Rounding a signed half-cent delta alternates between +0.01 and -0.01.
        // Compare the two reported amounts instead. Keep the original ledger precision.
        BigDecimal target = expected.setScale(LeaveDays.SCALE, RoundingMode.HALF_UP);
        BigDecimal difference = target.subtract(posted.setScale(LeaveDays.SCALE, RoundingMode.HALF_UP));
        if (difference.signum() != 0) {
            // HALF_UP ties change direction across zero. Preserve residual precision only
            // when the resulting ledger amount actually rounds to the target.
            if (posted.add(difference).setScale(LeaveDays.SCALE, RoundingMode.HALF_UP).compareTo(target) != 0
                    || target.signum() == 0) {
                difference = target.subtract(posted);
            }
            createAccrualTransaction(balance, history, difference.doubleValue(), year, month,
                    "Accrual for " + YearMonth.of(year, month)
                            + " reconciled with its final attendance after the month closed");
        }
        // Subsequent reads sum the ledger, including the rounded correction.
        return posted.add(BigDecimal.valueOf(difference.doubleValue()));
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
                                            Integer year, int startMonth, int currentMonth,
                                            double existing, PostedBalance history) {
        Integer qualifyingMonth = qualifyingMonth(employee, policy, year, startMonth, currentMonth);
        double expected = qualifyingMonth == null ? 0.0 : fullQuota(policy);
        double difference = LeaveDays.round(expected - LeaveDays.round(existing));
        if (difference != 0.0) {
            LocalDate date = LeaveYear.of(policy, year).month(qualifyingMonth != null ? qualifyingMonth : startMonth);
            createAccrualTransaction(balance, history, difference, date.getYear(), date.getMonthValue(), null);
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
        LeaveYear cycle = LeaveYear.of(policy, year);
        LocalDate qualifiesOn = joiningDate == null ? cycle.start() : joiningDate.toLocalDate().plusMonths(minServiceMonths);
        if (!qualifiesOn.isBefore(cycle.start().plusYears(1))) {
            return null;
        }
        int month = Math.max(startMonth, cycle.elapsed(qualifiesOn));
        return month <= currentMonth ? month : null;
    }

    private double fullQuota(LeavePolicy policy) {
        return policy.getAnnualQuota() == null ? 0.0 : policy.getAnnualQuota();
    }

    private BigDecimal calculateMonthlyAccrual(Employee employee, LeavePolicy policy, Integer year, Integer month,
                                           LocalDate today) {
        // Calculate the default monthly accrual
        BigDecimal defaultMonthlyAccrual;
        if (policy.getAccrualRatePerMonth() != null && policy.getAccrualRatePerMonth() > 0) {
            defaultMonthlyAccrual = BigDecimal.valueOf(policy.getAccrualRatePerMonth());
        } else if (policy.getAnnualQuota() != null && policy.getAnnualQuota() > 0) {
            defaultMonthlyAccrual = BigDecimal.valueOf(policy.getAnnualQuota())
                    .divide(BigDecimal.valueOf(12), MathContext.DECIMAL128);
        } else {
            // No valid quota configured - return 0
            return BigDecimal.ZERO;
        }

        // For past months or if attendance tracking isn't being used, return full accrual
        LocalDate monthStart = LocalDate.of(year, month, 1);
        LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());

        // If the month hasn't started yet, no accrual
        if (monthStart.isAfter(today)) {
            return BigDecimal.ZERO;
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

            return defaultMonthlyAccrual.multiply(BigDecimal.valueOf(effectiveDays))
                    .divide(BigDecimal.valueOf(totalWorkingDays), MathContext.DECIMAL128);

        } catch (RuntimeException e) {
            // A failed attendance query is not evidence that attendance was deleted.
            if (repairCurrentYear && LeaveYear.endingYear(policy, monthStart) == LeaveYear.endingYear(policy, today) && monthEnd.isBefore(today)) {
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

    private BigDecimal postedAccrual(Long balanceId, int year, int month) {
        return transactionRepository.findByBalanceAndTypeAndMonthYear(balanceId, TransactionType.ACCRUAL, month, year)
                .stream().map(row -> BigDecimal.valueOf(row.getDays()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private boolean hasAccrualTransaction(Long balanceId, Integer month, Integer year) {
        return transactionRepository.existsByLeaveBalanceIdAndTransactionTypeAndReferenceMonthAndReferenceYear(
                balanceId, TransactionType.ACCRUAL, month, year);
    }

    private static final class PostedBalance {
        private final BigDecimal base;
        private final BigDecimal quota;
        private BigDecimal raw;

        PostedBalance(double opening, double existing, double adjustments, double used, Double annualQuota) {
            base = BigDecimal.valueOf(opening).add(BigDecimal.valueOf(adjustments)).subtract(BigDecimal.valueOf(used));
            raw = BigDecimal.valueOf(existing);
            quota = annualQuota == null ? null : BigDecimal.valueOf(annualQuota);
        }

        double available() {
            return base.add(quota == null ? raw : raw.min(quota))
                    .setScale(LeaveDays.SCALE, RoundingMode.HALF_UP).doubleValue();
        }
    }

    private void createAccrualTransaction(LeaveBalance balance, PostedBalance history, double days,
                                          Integer year, Integer month, String description) {

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(balance.getEmployee());
        transaction.setOrganization(balance.getEmployee().getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ACCRUAL);
        transaction.setDays(days);
        transaction.setBalanceBefore(history.available());
        history.raw = history.raw.add(BigDecimal.valueOf(days));
        transaction.setBalanceAfter(history.available());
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
