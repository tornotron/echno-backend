package org.tornotron.echno_backend.leave;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceAdjustmentDto;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentCreationDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentDto;
import org.tornotron.echno_backend.leave.enums.EncashmentStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.leave.mapper.EarnedLeaveMapper;
import org.tornotron.echno_backend.leave.mapper.EarnedLeaveMapperImpl;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapperImpl;
import org.tornotron.echno_backend.leave.mapper.LeavePolicyMapperImpl;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Earned Leave accrual by days worked and encashment against a real CockroachDB: a rerun of the
 * accrual credits no month twice, the job stays inside the organization it runs for, encashment
 * below the threshold is refused, approval takes the days off the balance through the ledger, and
 * nobody decides their own request or cancels someone else's.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionalWorkRunner.class, TransactionRetryTemplate.class, SimpleMeterRegistry.class,
        LeaveBalanceMapperImpl.class, LeavePolicyMapperImpl.class, EarnedLeaveMapperImpl.class, TenantEntityHelper.class})
class EarnedLeaveAccrualAndEncashmentIT extends AbstractIntegrationTest {

    /** Mid-March 2027: January and February are closed, March is in progress. */
    private static final LocalDate TODAY = LocalDate.of(2027, 3, 10);
    private static final int YEAR = 2027;

    @Autowired private EntityManager em;
    @Autowired private LeaveBalanceRepository balanceRepository;
    @Autowired private LeavePolicyRepository policyRepository;
    @Autowired private LeaveTransactionRepository transactionRepository;
    @Autowired private LeaveRequestRepository requestRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private EarnedLeaveSettingsRepository settingsRepository;
    @Autowired private EarnedLeaveAccrualRepository accrualRepository;
    @Autowired private LeaveEncashmentRepository encashmentRepository;
    @Autowired private TransactionRetryTemplate retryTemplate;
    @Autowired private LeaveBalanceMapper balanceMapper;
    @Autowired private EarnedLeaveMapper earnedLeaveMapper;
    @Autowired private TenantEntityHelper tenantEntityHelper;

    private final CurrentEmployeeService currentEmployee = mock(CurrentEmployeeService.class);
    private final LeaveAccess leaveAccess = mock(LeaveAccess.class);

    private AccessFixtures fixtures;
    private Tenant a;
    private Tenant b;
    private Employee hr;
    private LeaveBalanceService balanceService;
    private EarnedLeaveAccrualService accrualService;
    private LeaveEncashmentService encashmentService;

    private record Tenant(Organization organization, Employee employee, LeavePolicy policy, Project site) {
    }

    @BeforeEach
    void twoOrganizations() {
        fixtures = new AccessFixtures(em);
        a = tenant("A");
        b = tenant("B");
        hr = fixtures.employee(a.organization(), "hr-" + System.nanoTime());
        em.flush();
        TenantContext.setCurrentOrgId(a.organization().getId());

        Clock clock = Clock.fixed(TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        LeaveAccrualService leaveAccrual = new LeaveAccrualService(balanceRepository, transactionRepository,
                requestRepository, attendanceRepository, clock);
        balanceService = new LeaveBalanceService(balanceRepository, policyRepository, transactionRepository,
                employeeRepository, mock(LeaveTransactionMapper.class), balanceMapper, leaveAccrual,
                LeaveCarryService.disabled(), retryTemplate);
        accrualService = new EarnedLeaveAccrualService(settingsRepository, accrualRepository, balanceRepository,
                transactionRepository, policyRepository, employeeRepository, attendanceRepository, balanceService,
                leaveAccrual, retryTemplate, earnedLeaveMapper);
        EarnedLeaveSettingsService settingsService = new EarnedLeaveSettingsService(settingsRepository,
                policyRepository, tenantEntityHelper);
        encashmentService = new LeaveEncashmentService(encashmentRepository, employeeRepository, settingsService,
                balanceService, currentEmployee, leaveAccess, earnedLeaveMapper);
        when(leaveAccess.allowsFor(anyString(), anyLong())).thenReturn(true);
        when(currentEmployee.currentEmployee()).thenReturn(Optional.of(a.employee()));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void aRerunCreditsNoMonthTwice() {
        // January: every weekday present, one of them on two projects; 21 days worked.
        weekdays(a, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 31), AttendanceStatus.PRESENT);
        day(a, LocalDate.of(YEAR, 1, 4), AttendanceStatus.LATE, fixtures.project(a.organization(), "Second site"));
        // February: ten days present and two half days, 11 days worked; the year reaches 32.
        weekdays(a, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 2, 12), AttendanceStatus.PRESENT);
        day(a, LocalDate.of(YEAR, 2, 15), AttendanceStatus.HALF_DAY, a.site());
        day(a, LocalDate.of(YEAR, 2, 16), AttendanceStatus.HALF_DAY, a.site());
        em.flush();

        int first = accrualService.accrueEmployee(a.employee().getId(), a.policy().getId(), TODAY);
        int second = accrualService.accrueEmployee(a.employee().getId(), a.policy().getId(), TODAY);
        // The organization pass first posts the HR employee's months, then finds nothing left.
        accrualService.accrueOrganization(TODAY);
        int third = accrualService.accrueOrganization(TODAY);

        assertThat(first).isEqualTo(2);
        assertThat(second).isZero();
        assertThat(third).isZero();
        List<EarnedLeaveAccrual> entries = accrualRepository.findByEmployee(a.employee().getId(),
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(entries).extracting(EarnedLeaveAccrual::getPeriodMonth).containsExactly(2, 1);
        assertThat(entries).extracting(EarnedLeaveAccrual::getDaysWorked).containsExactly(11.0, 21.0);
        // 21 days earn one block; 32 still one, so February credits nothing more.
        assertThat(entries).extracting(EarnedLeaveAccrual::getDaysCredited).containsExactly(0.0, 0.5);

        LeaveBalance balance = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                a.employee().getId(), a.policy().getId(), YEAR).orElseThrow();
        assertThat(transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.ACCRUAL))
                .isEqualTo(0.5);
        LeaveBalanceDto read = balanceService.getOrCalculateBalance(a.employee().getId(), a.policy().getId(), YEAR);
        // The month in progress is neither posted nor estimated by the monthly rule.
        assertThat(read.accrued()).isEqualTo(0.5);
    }

    @Test
    void theJobStaysInsideItsOrganization() {
        weekdays(a, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 31), AttendanceStatus.PRESENT);
        weekdays(b, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 31), AttendanceStatus.PRESENT);
        em.flush();

        accrualService.accrueOrganization(TODAY);

        assertThat(accrualRepository.existsByEmployeeIdAndLeavePolicyIdAndPeriodYearAndPeriodMonth(
                a.employee().getId(), a.policy().getId(), YEAR, 1)).isTrue();
        assertThat(accrualRepository.existsByEmployeeIdAndLeavePolicyIdAndPeriodYearAndPeriodMonth(
                b.employee().getId(), b.policy().getId(), YEAR, 1)).isFalse();
        // Another organization's employee and policy are not reachable from this one.
        assertThat(accrualService.accrueEmployee(b.employee().getId(), b.policy().getId(), TODAY)).isZero();
        assertThatThrownBy(() -> accrualService.listForEmployee(b.employee().getId(), new PageQuery()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> encashmentService.request(
                new LeaveEncashmentCreationDto(b.employee().getId(), 1.0, null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void encashmentBelowTheThresholdIsRefused() {
        grant(a, 35.5);

        assertThatThrownBy(() -> encashmentService.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 5.0, null)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("reaches 36 days; it is 35.5 days now");
        assertThat(encashmentRepository.existsByEmployeeIdAndStatus(a.employee().getId(), EncashmentStatus.PENDING))
                .isFalse();
    }

    @Test
    void approvalTakesTheDaysOffTheBalanceThroughTheLedger() {
        grant(a, 40.0);
        LeaveEncashmentDto requested = encashmentService.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 10.0, "Year-end"));
        assertThat(requested.status()).isEqualTo(EncashmentStatus.PENDING);
        assertThat(requested.balanceAtRequest()).isEqualTo(40.0);
        // A second request while one is pending would let the two together overdraw.
        assertThatThrownBy(() -> encashmentService.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 1.0, null)))
                .isInstanceOf(LeaveEncashmentConflictException.class)
                .hasMessageContaining("already has an encashment request waiting");

        when(currentEmployee.requireCurrentEmployee(anyString())).thenReturn(hr);
        LeaveEncashmentDto approved = encashmentService.approve(requested.id(), "Paid with March salary");

        assertThat(approved.status()).isEqualTo(EncashmentStatus.APPROVED);
        assertThat(approved.decidedById()).isEqualTo(hr.getId());
        assertThat(approved.leaveTransactionId()).isNotNull();
        LeaveTransaction debit = transactionRepository.findById(approved.leaveTransactionId()).orElseThrow();
        assertThat(debit.getTransactionType()).isEqualTo(TransactionType.ENCASHMENT);
        assertThat(debit.getDays()).isEqualTo(-10.0);
        assertThat(debit.getBalanceAfter()).isEqualTo(30.0);
        // A rebuild from the ledger keeps the encashed days as used.
        LeaveBalanceDto rebuilt = balanceService.recalculateBalance(a.employee().getId(), a.policy().getId(), YEAR);
        assertThat(rebuilt.used()).isEqualTo(10.0);
        assertThat(rebuilt.available()).isEqualTo(30.0);
        assertThatThrownBy(() -> encashmentService.approve(requested.id(), null))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void approvalIsRefusedOnceTheBalanceHasFallenBelowTheThreshold() {
        grant(a, 40.0);
        LeaveEncashmentDto requested = encashmentService.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 3.0, null));
        // HR corrects an over-credit after the request was raised: 40 becomes 35.
        grant(a, -5.0);

        when(currentEmployee.requireCurrentEmployee(anyString())).thenReturn(hr);
        assertThatThrownBy(() -> encashmentService.approve(requested.id(), null))
                .isInstanceOf(LeaveEncashmentConflictException.class)
                .hasMessageContaining("below the encashment threshold of 36 days");

        assertThat(encashmentRepository.findById(requested.id()).orElseThrow().getStatus())
                .isEqualTo(EncashmentStatus.PENDING);
        assertThat(transactionRepository.findByEmployeeIdOrderByCreatedAtDesc(a.employee().getId()))
                .extracting(LeaveTransaction::getTransactionType)
                .doesNotContain(TransactionType.ENCASHMENT);
    }

    @Test
    void aMonthlyAccrualAlreadyOnTheMonthIsNettedOutSoTheMonthHoldsTheDaysWorkedCreditOnly() {
        // January: 21 days worked, one block of 20, so the days-worked credit is 0.5.
        weekdays(a, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 31), AttendanceStatus.PRESENT);
        em.flush();
        balanceService.getOrCalculateBalance(a.employee().getId(), a.policy().getId(), YEAR);
        LeaveBalance balance = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                a.employee().getId(), a.policy().getId(), YEAR).orElseThrow();
        // The old monthly rule already credited January (15 / 12 = 1.25 days).
        LeaveTransaction monthly = new LeaveTransaction();
        monthly.setEmployee(a.employee());
        monthly.setOrganization(a.organization());
        monthly.setLeaveBalance(balance);
        monthly.setTransactionType(TransactionType.ACCRUAL);
        monthly.setDays(1.25);
        monthly.setBalanceBefore(0.0);
        monthly.setBalanceAfter(1.25);
        monthly.setTransactionDate(LocalDate.of(YEAR, 1, 1));
        monthly.setReferenceMonth(1);
        monthly.setReferenceYear(YEAR);
        monthly.setDescription("Monthly accrual for 2027-01");
        transactionRepository.saveAndFlush(monthly);

        accrualService.accrueEmployee(a.employee().getId(), a.policy().getId(), LocalDate.of(YEAR, 2, 10));

        assertThat(transactionRepository.findByBalanceAndTypeAndMonthYear(
                        balance.getId(), TransactionType.ACCRUAL, 1, YEAR))
                .extracting(LeaveTransaction::getDays).containsExactlyInAnyOrder(1.25, -0.75);
        assertThat(transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.ACCRUAL))
                .isEqualTo(0.5);
        assertThat(balanceService.getOrCalculateBalance(a.employee().getId(), a.policy().getId(), YEAR).accrued())
                .isEqualTo(0.5);
    }

    @Test
    void aYearsAccrualStopsAtTheAnnualQuota() {
        EarnedLeaveSettings settings = settingsRepository.findByOrganizationId(a.organization().getId()).orElseThrow();
        settings.setAccrualDays(10.0);
        settings.setAccrualPerDaysWorked(10);
        // January: 21 days worked, two blocks of 10, so 20 days earned against a quota of 15.
        weekdays(a, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 31), AttendanceStatus.PRESENT);
        // February: 11 more, a third block, still nothing past the quota.
        weekdays(a, LocalDate.of(YEAR, 2, 1), LocalDate.of(YEAR, 2, 15), AttendanceStatus.PRESENT);
        em.flush();

        accrualService.accrueEmployee(a.employee().getId(), a.policy().getId(), TODAY);

        LeaveBalance balance = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                a.employee().getId(), a.policy().getId(), YEAR).orElseThrow();
        assertThat(transactionRepository.sumDaysByBalanceAndType(balance.getId(), TransactionType.ACCRUAL))
                .isEqualTo(15.0);
        List<EarnedLeaveAccrual> entries = accrualRepository.findByEmployee(a.employee().getId(),
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(entries).extracting(EarnedLeaveAccrual::getDaysCredited).containsExactly(0.0, 15.0);
    }

    @Test
    void encashedDaysDoNotCarryIntoTheNextYearWhenCarryIsReconciled() {
        // December 2026: 40 days granted on top of the year's accrual, then 30 encashed and approved.
        LeaveBalanceService lastYear = balanceService(LocalDate.of(YEAR - 1, 12, 15), LeaveCarryService.disabled());
        LeaveEncashmentService encash = new LeaveEncashmentService(encashmentRepository, employeeRepository,
                new EarnedLeaveSettingsService(settingsRepository, policyRepository, tenantEntityHelper),
                lastYear, currentEmployee, leaveAccess, earnedLeaveMapper);
        lastYear.adjustBalance(new LeaveBalanceAdjustmentDto(a.employee().getId(), a.policy().getId(),
                40.0, "Opening Earned Leave", hr.getId()));
        double beforeEncashment = lastYear.getOrCalculateBalance(
                a.employee().getId(), a.policy().getId(), YEAR - 1).available();
        LeaveEncashmentDto requested = encash.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 30.0, null));
        when(currentEmployee.requireCurrentEmployee(anyString())).thenReturn(hr);
        encash.approve(requested.id(), null);
        double leftOver = lastYear.getOrCalculateBalance(a.employee().getId(), a.policy().getId(), YEAR - 1)
                .available();
        assertThat(leftOver).isEqualTo(LeaveDays.round(beforeEncashment - 30.0));

        // The year rolls with carry reconciliation on: the carry is rebuilt from last year's ledger.
        LeaveCarryService reconciling = new LeaveCarryService(balanceRepository, transactionRepository,
                requestRepository, true, LocalDate.of(YEAR, 1, 1), clockOn(TODAY));
        balanceService(TODAY, reconciling).getOrCalculateBalance(a.employee().getId(), a.policy().getId(), YEAR);

        LeaveBalance opened = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                a.employee().getId(), a.policy().getId(), YEAR).orElseThrow();
        assertThat(opened.getCarryForwardFromPrevious()).isEqualTo(leftOver);
    }

    private static Clock clockOn(LocalDate date) {
        return Clock.fixed(date.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
    }

    private LeaveBalanceService balanceService(LocalDate today, LeaveCarryService carry) {
        LeaveAccrualService accrual = new LeaveAccrualService(balanceRepository, transactionRepository,
                requestRepository, attendanceRepository, clockOn(today));
        return new LeaveBalanceService(balanceRepository, policyRepository, transactionRepository,
                employeeRepository, mock(LeaveTransactionMapper.class), balanceMapper, accrual, carry, retryTemplate);
    }

    @Test
    void nobodyDecidesTheirOwnRequestOrCancelsAnotherEmployeesRequest() {
        grant(a, 40.0);
        LeaveEncashmentDto requested = encashmentService.request(
                new LeaveEncashmentCreationDto(a.employee().getId(), 4.0, null));

        when(currentEmployee.requireCurrentEmployee(anyString())).thenReturn(a.employee());
        assertThatThrownBy(() -> encashmentService.approve(requested.id(), null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> encashmentService.reject(requested.id(), null))
                .isInstanceOf(AccessDeniedException.class);

        when(leaveAccess.allowsFor(eq("edit"), eq(a.employee().getId()))).thenReturn(false);
        assertThatThrownBy(() -> encashmentService.cancel(requested.id(), null))
                .isInstanceOf(AccessDeniedException.class);

        LeaveEncashment stored = encashmentRepository.findById(requested.id()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(EncashmentStatus.PENDING);
        assertThat(transactionRepository.findByEmployeeIdOrderByCreatedAtDesc(a.employee().getId()))
                .extracting(LeaveTransaction::getTransactionType)
                .doesNotContain(TransactionType.ENCASHMENT);
    }

    private Tenant tenant(String name) {
        Organization organization = fixtures.organization("Earned " + name + " " + System.nanoTime());
        Employee employee = fixtures.employee(organization, "earner-" + name + "-" + System.nanoTime());
        employee.setJoiningDate(LocalDateTime.of(2026, 1, 1, 0, 0));
        Project site = fixtures.project(organization, "Site " + name);
        LeavePolicy policy = new LeavePolicy();
        policy.setOrganization(organization);
        policy.setLeaveTypeCode("EL");
        policy.setLeaveTypeName("Earned Leave");
        policy.setAnnualQuota(15.0);
        policy.setIsActive(true);
        policy.setDaysWorkedAccrualFrom(LocalDate.of(YEAR, 1, 1));
        em.persist(policy);
        EarnedLeaveSettings settings = new EarnedLeaveSettings();
        settings.setOrganization(organization);
        settings.setLeavePolicy(policy);
        settings.setAccrualEnabled(true);
        em.persist(settings);
        return new Tenant(organization, employee, policy, site);
    }

    private void grant(Tenant tenant, double days) {
        balanceService.adjustBalance(new LeaveBalanceAdjustmentDto(tenant.employee().getId(), tenant.policy().getId(),
                days, "Opening Earned Leave", hr.getId()));
    }

    private void weekdays(Tenant tenant, LocalDate from, LocalDate to, AttendanceStatus status) {
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                day(tenant, date, status, tenant.site());
            }
        }
    }

    private void day(Tenant tenant, LocalDate date, AttendanceStatus status, Project site) {
        em.persist(Attendance.builder()
                .employeeId(tenant.employee().getId())
                .employeeName(tenant.employee().getEmployeeName())
                .attendanceDate(date)
                .projectId(site.getId())
                .projectName(site.getProjectName())
                .status(status)
                .approvalStatus(ApprovalStatus.PENDING)
                .organization(tenant.organization())
                .build());
    }
}
