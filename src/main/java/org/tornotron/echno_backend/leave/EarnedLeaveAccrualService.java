package org.tornotron.echno_backend.leave;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveAccrualDto;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.leave.mapper.EarnedLeaveMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Credits Earned Leave by days worked, one closed calendar month at a time, at the organization's
 * rate ({@link EarnedLeaveSettings}: 0.5 day per 20 days worked by default).
 *
 * <h2>Days worked</h2>
 * Read from the attendance module, one figure per calendar date (an employee can hold a row on
 * more than one project for the same date):
 * <ul>
 *   <li>1 for a date with any row whose status is PRESENT, or one of the statuses the attendance
 *       module derives for a day that met the shift's minimum hours: LATE, EARLY_CHECKOUT and
 *       OVERTIME;</li>
 *   <li>0.5 for a date whose best row is HALF_DAY;</li>
 *   <li>0 otherwise: ABSENT, LEAVE, WEEKLY_OFF, HOLIDAY and PENDING_REGULARIZATION.</li>
 * </ul>
 * A row an approver REJECTED does not count, and neither does a PENDING row held for a punch outside
 * the geofence; any other PENDING or APPROVED row does. A row rejected after its month was posted
 * is not clawed back.
 *
 * <h2>Credit</h2>
 * Days worked accumulate over the leave year. A month credits the whole blocks the year's days
 * worked have reached that earlier months did not credit, so days short of a block carry into the
 * next month of the same leave year and are dropped when the year ends. The policy's annual quota,
 * if it has one, caps what a year's ledger accrues. A monthly accrual already posted for the month
 * is netted out, so the month holds the days-worked credit only.
 *
 * <h2>Idempotence</h2>
 * Each employee, policy and month gets one {@link EarnedLeaveAccrual} entry, written even when the
 * month credits nothing, together with the ACCRUAL row on the leave ledger. The month is posted
 * under the balance row's write lock after checking for an entry, and the entry's unique key is the
 * backstop, so running the job again, or on two replicas at once, credits no month twice. A month
 * is posted only after it closes; attendance changed after that does not move it, which is how
 * monthly accrual treats a closed month too, and HR corrects it with a balance adjustment.
 */
@Slf4j
@Service
public class EarnedLeaveAccrualService {

    /** Statuses for a day that met the shift's minimum hours. */
    static final Set<AttendanceStatus> FULL_DAY = EnumSet.of(
            AttendanceStatus.PRESENT, AttendanceStatus.LATE, AttendanceStatus.EARLY_CHECKOUT, AttendanceStatus.OVERTIME);

    private final EarnedLeaveSettingsRepository settingsRepository;
    private final EarnedLeaveAccrualRepository accrualRepository;
    private final LeaveBalanceRepository balanceRepository;
    private final LeaveTransactionRepository transactionRepository;
    private final LeavePolicyRepository policyRepository;
    private final EmployeeRepository employeeRepository;
    private final AttendanceRepository attendanceRepository;
    private final LeaveBalanceService balanceService;
    private final LeaveAccrualService leaveAccrualService;
    private final TransactionRetryTemplate transactions;
    private final EarnedLeaveMapper mapper;
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    public EarnedLeaveAccrualService(EarnedLeaveSettingsRepository settingsRepository,
                                     EarnedLeaveAccrualRepository accrualRepository,
                                     LeaveBalanceRepository balanceRepository,
                                     LeaveTransactionRepository transactionRepository,
                                     LeavePolicyRepository policyRepository,
                                     EmployeeRepository employeeRepository,
                                     AttendanceRepository attendanceRepository,
                                     LeaveBalanceService balanceService,
                                     LeaveAccrualService leaveAccrualService,
                                     TransactionRetryTemplate transactions,
                                     EarnedLeaveMapper mapper) {
        this.settingsRepository = settingsRepository;
        this.accrualRepository = accrualRepository;
        this.balanceRepository = balanceRepository;
        this.transactionRepository = transactionRepository;
        this.policyRepository = policyRepository;
        this.employeeRepository = employeeRepository;
        this.attendanceRepository = attendanceRepository;
        this.balanceService = balanceService;
        this.leaveAccrualService = leaveAccrualService;
        this.transactions = transactions;
        this.mapper = mapper;
    }

    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /** Today at the sites. */
    LocalDate today() {
        return LocalDate.now(siteClock);
    }

    /**
     * Posts every closed month not yet accrued for every employee of the current organization.
     * Each month of each employee commits on its own, so one failure costs only that month, which
     * the next run picks up.
     *
     * @return How many months were posted.
     */
    public int accrueOrganization(LocalDate today) {
        Long organizationId = TenantContext.getCurrentOrgId();
        // Read in a transaction of its own: the tenant filter is only on inside one.
        Plan plan = transactions.execute("EarnedLeaveAccrualService.organizationPlan", () -> {
            EarnedLeaveSettings settings = settingsRepository.findByOrganizationId(organizationId).orElse(null);
            if (settings == null || !Boolean.TRUE.equals(settings.getAccrualEnabled())
                    || settings.getLeavePolicy() == null) {
                return new Plan(null, List.of());
            }
            List<Long> employees = employeeRepository.findEmployeesByOrganization_Id(organizationId).stream()
                    .filter(employee -> EmployeeStatus.actsForTheOrganization(employee.getStatus()))
                    .map(Employee::getId)
                    .toList();
            return new Plan(settings.getLeavePolicy().getId(), employees);
        });
        if (plan.policyId() == null) {
            return 0;
        }
        int posted = 0;
        for (Long employeeId : plan.employeeIds()) {
            try {
                posted += accrueEmployee(employeeId, plan.policyId(), today);
            } catch (RuntimeException e) {
                log.error("Earned Leave accrual failed for employee {} in organization {}: {}",
                        employeeId, organizationId, e.getMessage(), e);
            }
        }
        return posted;
    }

    private record Plan(Long policyId, List<Long> employeeIds) {
    }

    /**
     * Posts the employee's closed months not yet accrued: from the later of the month days-worked
     * accrual started, the employee's joining month and the start of the previous leave year, to
     * the month before {@code today}.
     *
     * @return How many months were posted.
     */
    public int accrueEmployee(Long employeeId, Long policyId, LocalDate today) {
        List<YearMonth> months = transactions.execute("EarnedLeaveAccrualService.employeePlan",
                () -> unpostedMonths(employeeId, policyId, today));
        int posted = 0;
        for (YearMonth month : months) {
            int year = leaveYearOf(policyId, month);
            // Opens the balance the way every read does, carry-forward included, in its own transaction.
            balanceService.getOrCalculateBalance(employeeId, policyId, year);
            if (Boolean.TRUE.equals(transactions.execute("EarnedLeaveAccrualService.postMonth",
                    () -> postMonth(employeeId, policyId, year, month)))) {
                posted++;
            }
        }
        return posted;
    }

    private int leaveYearOf(Long policyId, YearMonth month) {
        return transactions.execute("EarnedLeaveAccrualService.leaveYear", () -> LeaveYear.endingYear(
                policyRepository.findByIdAndOrganization_Id(policyId, TenantContext.getCurrentOrgId()).orElseThrow(),
                month.atDay(1)));
    }

    private List<YearMonth> unpostedMonths(Long employeeId, Long policyId, LocalDate today) {
        Long organizationId = TenantContext.getCurrentOrgId();
        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(policyId, organizationId).orElse(null);
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, organizationId).orElse(null);
        if (policy == null || employee == null || policy.getDaysWorkedAccrualFrom() == null
                || !LeavePolicyEligibility.appliesTo(employee, policy)) {
            return List.of();
        }
        YearMonth first = YearMonth.from(policy.getDaysWorkedAccrualFrom());
        YearMonth previousYearStart = YearMonth.from(LeaveYear.of(policy, LeaveYear.endingYear(policy, today) - 1).start());
        if (previousYearStart.isAfter(first)) {
            first = previousYearStart;
        }
        if (employee.getJoiningDate() != null) {
            YearMonth joined = YearMonth.from(employee.getJoiningDate());
            if (joined.isAfter(first)) {
                first = joined;
            }
        }
        YearMonth lastClosed = YearMonth.from(today).minusMonths(1);
        List<YearMonth> months = new ArrayList<>();
        for (YearMonth month = first; !month.isAfter(lastClosed); month = month.plusMonths(1)) {
            if (!accrualRepository.existsByEmployeeIdAndLeavePolicyIdAndPeriodYearAndPeriodMonth(
                    employeeId, policyId, month.getYear(), month.getMonthValue())) {
                months.add(month);
            }
        }
        return months;
    }

    /**
     * Posts one month under the balance's write lock. Answers false when another run posted it
     * first, or when the balance does not exist because the month precedes the employee's first
     * leave year.
     */
    boolean postMonth(Long employeeId, Long policyId, int year, YearMonth month) {
        Long organizationId = TenantContext.getCurrentOrgId();
        LeaveBalance balance = balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year)
                .orElse(null);
        if (balance == null || accrualRepository.existsByEmployeeIdAndLeavePolicyIdAndPeriodYearAndPeriodMonth(
                employeeId, policyId, month.getYear(), month.getMonthValue())) {
            return false;
        }
        EarnedLeaveSettings settings = settingsRepository.findByOrganizationId(organizationId).orElseThrow();
        Employee employee = balance.getEmployee();
        double worked = daysWorked(attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(
                employeeId, month.atDay(1), month.atEndOfMonth()));
        double workedBefore = nz(accrualRepository.sumDaysWorkedByBalance(balance.getId()));
        double creditedBefore = nz(accrualRepository.sumDaysCreditedByBalance(balance.getId()));
        double credit = credit(workedBefore + worked, creditedBefore,
                settings.getAccrualDays(), settings.getAccrualPerDaysWorked());

        // A monthly accrual may already sit on the month: posted by an instance still running the
        // old rule during a deploy, or before the policy was stamped. Net it out so the month ends
        // up holding the days-worked credit and nothing else.
        double alreadyThisMonth = LeaveDays.round(transactionRepository.findByBalanceAndTypeAndMonthYear(
                        balance.getId(), TransactionType.ACCRUAL, month.getMonthValue(), month.getYear())
                .stream().mapToDouble(LeaveTransaction::getDays).sum());
        // The annual quota caps the year, so the ledger never holds more accrual than the balance shows.
        Double quota = balance.getLeavePolicy().getAnnualQuota();
        if (quota != null) {
            double otherMonths = LeaveDays.round(nz(transactionRepository.sumDaysByBalanceAndType(
                    balance.getId(), TransactionType.ACCRUAL)) - alreadyThisMonth);
            credit = Math.max(0.0, Math.min(credit, LeaveDays.round(quota - otherMonths)));
        }
        double posting = LeaveDays.round(credit - alreadyThisMonth);

        double before = balance.getAvailableBalance();
        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(employee);
        transaction.setOrganization(employee.getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ACCRUAL);
        transaction.setDays(posting);
        transaction.setBalanceBefore(before);
        transaction.setBalanceAfter(LeaveDays.round(before + posting));
        transaction.setTransactionDate(month.atDay(1));
        transaction.setReferenceMonth(month.getMonthValue());
        transaction.setReferenceYear(month.getYear());
        transaction.setDescription("Earned by days worked in " + month + ": " + worked + " days worked at "
                + settings.getAccrualDays() + " per " + settings.getAccrualPerDaysWorked()
                + (alreadyThisMonth == 0.0 ? "" : ", replacing " + alreadyThisMonth + " days of monthly accrual"));
        transaction = transactionRepository.save(transaction);

        EarnedLeaveAccrual entry = new EarnedLeaveAccrual();
        entry.setOrganization(employee.getOrganization());
        entry.setEmployee(employee);
        entry.setLeavePolicy(balance.getLeavePolicy());
        entry.setLeaveBalance(balance);
        entry.setLeaveTransaction(transaction);
        entry.setPeriodYear(month.getYear());
        entry.setPeriodMonth(month.getMonthValue());
        entry.setDaysWorked(worked);
        entry.setAccrualDays(settings.getAccrualDays());
        entry.setAccrualPerDaysWorked(settings.getAccrualPerDaysWorked());
        entry.setDaysCredited(credit);
        accrualRepository.saveAndFlush(entry);

        leaveAccrualService.recalculate(balance, leaveAccrualService.calculationTime());
        return true;
    }

    /** An employee's accrual entries, newest month first. */
    @Transactional(readOnly = true)
    public PageResponse<EarnedLeaveAccrualDto> listForEmployee(Long employeeId, PageQuery page) {
        employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new org.tornotron.echno_backend.common.exception.ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));
        Pageable pageable = PageRequest.of(page.getPageNo(), page.getPageSize());
        return PageResponse.of(accrualRepository.findByEmployee(employeeId, pageable), mapper::toAccrualDto);
    }

    /**
     * Days worked in a set of attendance rows, per the rule in the class comment.
     */
    static double daysWorked(List<Attendance> records) {
        if (records == null || records.isEmpty()) {
            return 0.0;
        }
        Map<LocalDate, Double> byDate = records.stream()
                .filter(EarnedLeaveAccrualService::counts)
                .collect(Collectors.toMap(Attendance::getAttendanceDate, EarnedLeaveAccrualService::dayValue, Math::max));
        return LeaveDays.round(byDate.values().stream().mapToDouble(Double::doubleValue).sum());
    }

    /**
     * Whether a row counts at all: not one an approver rejected, and not one still waiting on a
     * decision about a punch outside the site's geofence.
     */
    private static boolean counts(Attendance row) {
        if (row.getApprovalStatus() == ApprovalStatus.REJECTED) {
            return false;
        }
        return !(row.getApprovalStatus() == ApprovalStatus.PENDING
                && Boolean.TRUE.equals(row.getRequiresGeofenceApproval()));
    }

    private static double dayValue(Attendance row) {
        if (FULL_DAY.contains(row.getStatus())) {
            return 1.0;
        }
        return row.getStatus() == AttendanceStatus.HALF_DAY ? 0.5 : 0.0;
    }

    /**
     * The credit a month adds: the whole blocks of {@code perDaysWorked} in the leave year's days
     * worked so far, at {@code accrualDays} each, less what earlier months of the year credited.
     * Never negative, so lowering the rate mid-year takes nothing back.
     */
    static double credit(double workedInYear, double creditedBefore, double accrualDays, int perDaysWorked) {
        if (perDaysWorked <= 0 || accrualDays <= 0) {
            return 0.0;
        }
        double due = Math.floor(workedInYear / perDaysWorked) * accrualDays;
        return Math.max(0.0, LeaveDays.round(due - creditedBefore));
    }

    private static double nz(Double value) {
        return value == null ? 0.0 : value;
    }
}
