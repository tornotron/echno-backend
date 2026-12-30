package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.tornotron.echno_backend.leave.dto.LeaveRequestDto;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.WeekendHolidayTreatment;
import org.tornotron.echno_backend.leave.mapper.LeaveRequestMapper;
import org.tornotron.echno_backend.organization.Organization;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * A pending request is charged under the policy's treatment at the moment it is approved, and
 * the hold taken at submission is released at the figure it was taken at.
 *
 * <p>The request below was submitted as four days (Fri to Mon, counted end to end) and the
 * policy has since moved to EXCLUDE_NON_WORKING_DAYS. Approval releases the four-day hold and
 * deducts the two days the treatment now charges; nothing already approved is touched, because
 * this runs only inside the approval.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveApprovalChargeSettlementTest {

    @Mock private LeaveApprovalRepository approvalRepository;
    @Mock private LeaveRequestRepository requestRepository;
    @Mock private LeaveBalanceRepository balanceRepository;
    @Mock private LeaveTransactionRepository transactionRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private CurrentEmployeeService currentEmployeeService;
    @Mock private LeaveAccess leaveAccess;
    @Mock private LeaveCalendarService calendarService;
    @Mock private NotificationService notificationService;
    @Mock private LeaveRequestMapper leaveRequestMapper;
    @Mock private LeaveRequestValidator leaveRequestValidator;

    private LeaveApprovalService service;
    private LeaveRequest request;
    private LeaveBalance balance;

    @BeforeEach
    void setUp() {
        service = new LeaveApprovalService(approvalRepository, requestRepository, balanceRepository,
                transactionRepository, employeeRepository, currentEmployeeService, leaveAccess,
                calendarService, notificationService, leaveRequestMapper, leaveRequestValidator,
                org.mockito.Mockito.mock(org.tornotron.echno_backend.modules.access.api.AccessRoleHolders.class), LeaveCarryService.disabled(), org.mockito.Mockito.mock(LeaveAccrualService.class));

        Organization org = new Organization();
        org.setId(1L);
        Employee applicant = new Employee();
        applicant.setId(20L);
        applicant.setOrganization(org);
        LeavePolicy policy = new LeavePolicy();
        policy.setId(5L);
        policy.setWeekendHolidayTreatment(WeekendHolidayTreatment.EXCLUDE_NON_WORKING_DAYS);

        request = new LeaveRequest();
        request.setId(99L);
        request.setEmployee(applicant);
        request.setOrganization(org);
        request.setLeavePolicy(policy);
        request.setStartDate(LocalDate.of(2026, 8, 28));
        request.setEndDate(LocalDate.of(2026, 8, 31));
        request.setTotalDays(4.0);
        request.setDeductionRule(WeekendHolidayTreatment.CHARGE_ALL_DAYS);
        request.setStatus(LeaveStatus.PENDING_APPROVAL);

        balance = new LeaveBalance();
        balance.setAccrued(12.0);
        balance.setUsed(1.0);
        balance.setPending(4.0);
        balance.setOpeningBalance(0.0);
        balance.setCarryForwardFromPrevious(0.0);

        when(requestRepository.save(any(LeaveRequest.class))).thenAnswer(i -> i.getArgument(0));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(anyLong(), anyLong(), anyInt()))
                .thenReturn(Optional.of(balance));
        when(leaveRequestValidator.charge(any(), any(), any(), any(), any()))
                .thenReturn(new LeaveCharge(2.0, 4.0, 2, WeekendHolidayTreatment.EXCLUDE_NON_WORKING_DAYS));
    }

    private void approveAsSoleApprover() {
        Employee manager = new Employee();
        manager.setId(30L);
        manager.setOrganization(request.getOrganization());
        request.getEmployee().setManager(manager);
        request.setMaxApprovalLevel(1);
        request.setCurrentApprovalLevel(1);
        request.setCurrentApprover(manager);
        LeaveApproval pending = new LeaveApproval();
        pending.setApprover(manager);
        pending.setApprovalLevel(1);
        when(requestRepository.lockByIdAndOrganizationId(any(), any())).thenReturn(Optional.of(request));
        when(currentEmployeeService.requireCurrentEmployee(any())).thenReturn(manager);
        when(approvalRepository.findFirstByLeaveRequestIdAndApprovalLevelAndActionOrderByCreatedAtDesc(
                any(), any(), any())).thenReturn(Optional.of(pending));
        when(leaveRequestMapper.toDto(any(LeaveRequest.class))).thenReturn(LeaveRequestDto.builder().build());
        service.approve(99L, new org.tornotron.echno_backend.leave.dto.LeaveApprovalActionDto(null, null));
    }

    @Test
    void approvalOfAPendingRequest_chargesUnderTheCurrentTreatment_andReleasesTheOriginalHold() {
        approveAsSoleApprover();

        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
        assertThat(request.getTotalDays()).isEqualTo(2.0);
        assertThat(request.getDeductionRule()).isEqualTo(WeekendHolidayTreatment.EXCLUDE_NON_WORKING_DAYS);
        assertThat(balance.getPending()).isEqualTo(0.0);
        assertThat(balance.getUsed()).isEqualTo(3.0);
    }

    @Test
    void finalizingDuringSubmission_releasesNoHold_becauseNoneWasTaken() {
        // No approver resolvable: the chain finalizes before the submitting service takes the
        // hold, so the 4.0 pending here belongs to some other request and must survive.
        service.initializeApprovalChain(request);

        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
        assertThat(balance.getPending()).isEqualTo(4.0);
        assertThat(balance.getUsed()).isEqualTo(3.0);
    }

    @Test
    void aRequestRechargedToZero_isRefusedRatherThanApprovedAtNothing() {
        when(leaveRequestValidator.charge(any(), any(), any(), any(), any()))
                .thenReturn(new LeaveCharge(0.0, 4.0, 4, WeekendHolidayTreatment.EXCLUDE_NON_WORKING_DAYS));

        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .isInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class)
                .hasMessageContaining("withdrawn");
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.PENDING_APPROVAL);
    }

    @Test
    void aRequestRechargedBeyondTheBalance_isRefused() {
        // Held 4, now charged 12 under SANDWICH across a long weekend, with 11 available after the
        // hold is released: refused, and the request stays pending for the employee to amend.
        when(leaveRequestValidator.charge(any(), any(), any(), any(), any()))
                .thenReturn(new LeaveCharge(12.0, 12.0, 0, WeekendHolidayTreatment.SANDWICH));
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(anyLong(), anyLong(), anyInt()))
                .thenReturn(Optional.of(balance));

        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .isInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class)
                .hasMessageContaining("11.0 days are available");
        assertThat(request.getTotalDays()).isEqualTo(4.0);
    }

    private final org.tornotron.echno_backend.attendance.AttendanceRepository attendance =
            org.mockito.Mockito.mock(org.tornotron.echno_backend.attendance.AttendanceRepository.class);

    private LeaveBalance decemberEstimate(double estimate, int presentDays) {
        withReconciliation(4);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        request.getEmployee().setJoiningDate(LocalDate.of(2025, 12, 1).atStartOfDay());
        request.getLeavePolicy().setAccrualRatePerMonth(23.0);
        LeaveBalance previous = new LeaveBalance();
        previous.setId(9L);
        previous.setYear(2025);
        previous.setEmployee(request.getEmployee());
        previous.setLeavePolicy(request.getLeavePolicy());
        previous.setLastCalculatedAt(LocalDate.of(2025, 12, 15).atStartOfDay());
        previous.setAccrued(estimate);
        previous.setOpeningBalance(0.0);
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2025))
                .thenReturn(Optional.of(previous));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2025))
                .thenReturn(Optional.of(previous));
        var day = new org.tornotron.echno_backend.attendance.Attendance();
        day.setStatus(org.tornotron.echno_backend.attendance.enums.AttendanceStatus.PRESENT);
        when(attendance.findByEmployeeIdAndAttendanceDateBetween(anyLong(), any(), any()))
                .thenReturn(java.util.Collections.nCopies(presentDays, day));
        return previous;
    }

    @Test
    void approvalClosesDecemberBeforeRejectingAnUnderfundedEstimate() {
        LeaveBalance previous = decemberEstimate(2, 5);
        approveAsSoleApprover();
        assertThat(previous.getAccrued()).isEqualTo(5.0);
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
    }

    @Test
    void approvalCannotSpendAnInflatedDecemberEstimate() {
        LeaveBalance previous = decemberEstimate(5, 2);
        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .hasMessageContaining("2.0 days are available");
        assertThat(previous.getAccrued()).isEqualTo(2.0);
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.PENDING_APPROVAL);
    }

    private void withReconciliation(double charged) {
        var clock = java.time.Clock.fixed(java.time.Instant.parse("2026-02-01T00:00:00Z"), java.time.ZoneOffset.UTC);
        var carry = new LeaveCarryService(balanceRepository, transactionRepository, requestRepository, true,
                LocalDate.of(2026, 1, 1), clock);
        service = new LeaveApprovalService(approvalRepository, requestRepository, balanceRepository,
                transactionRepository, employeeRepository, currentEmployeeService, leaveAccess,
                calendarService, notificationService, leaveRequestMapper, leaveRequestValidator,
                org.mockito.Mockito.mock(org.tornotron.echno_backend.modules.access.api.AccessRoleHolders.class), carry,
                new LeaveAccrualService(balanceRepository, transactionRepository, requestRepository, attendance, clock));
        balance.setYear(2026);
        balance.setLastCalculatedAt(LocalDate.of(2026, 2, 1).atStartOfDay());
        balance.setLastCalculationMonth(2);
        balance.setId(10L);
        balance.setLeavePolicy(request.getLeavePolicy());
        balance.setEmployee(request.getEmployee());
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2026))
                .thenReturn(Optional.of(balance));
        when(leaveRequestValidator.charge(any(), any(), any(), any(), any()))
                .thenReturn(new LeaveCharge(charged, charged, 0, WeekendHolidayTreatment.SANDWICH));
    }

    @Test
    void approvalRefreshesStaleAttendanceAndReleasesOnlyItsOwnHold() {
        withReconciliation(4);
        balance.setLastCalculatedAt(LocalDate.of(2026, 1, 15).atStartOfDay());
        balance.setAccrued(1.0);
        balance.setPending(5.0);
        request.getLeavePolicy().setAccrualRatePerMonth(22.0);
        request.getLeavePolicy().setAnnualQuota(5.0);
        var day = new org.tornotron.echno_backend.attendance.Attendance();
        day.setStatus(org.tornotron.echno_backend.attendance.enums.AttendanceStatus.PRESENT);
        when(attendance.findByEmployeeIdAndAttendanceDateBetween(anyLong(), any(), any()))
                .thenReturn(java.util.Collections.nCopies(5, day));
        approveAsSoleApprover();
        assertThat(balance.getAccrued()).isEqualTo(5.0);
        assertThat(balance.getPending()).isEqualTo(1.0);
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
    }

    @Test
    void pendingApprovalCannotSpendCarryAlreadyUsedBySuccessor() {
        withReconciliation(4);
        request.getEmployee().setJoiningDate(LocalDate.of(2025, 1, 1).atStartOfDay());
        balance.setAccrued(4.0);
        balance.setUsed(0.0);
        LeaveBalance next = new LeaveBalance();
        next.setEmployee(request.getEmployee());
        next.setLeavePolicy(request.getLeavePolicy());
        next.setYear(2027);
        next.setOpeningBalance(4.0);
        next.setUsed(4.0);
        next.setPending(0.0);
        next.setAccrued(0.0);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYearGreaterThanOrderByYearDesc(20L, 5L, 2026))
                .thenReturn(java.util.List.of(next));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2025))
                .thenReturn(Optional.empty());
        when(requestRepository.sumPendingDaysByEmployeePolicyYear(20L, 5L, 2026)).thenReturn(4.0);
        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .hasMessageContaining("following cycle");
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.PENDING_APPROVAL);
        assertThat(next.getBookableBalance()).isZero();
        var order = org.mockito.Mockito.inOrder(balanceRepository);
        order.verify(balanceRepository).findByEmployeeIdAndLeavePolicyIdAndYearGreaterThanOrderByYearDesc(20L, 5L, 2026);
        order.verify(balanceRepository).lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2026);
    }

    @Test
    void approvalClosesItsOwnDecemberEstimateBeforeCapacityCheck() {
        withReconciliation(4);
        request.setStartDate(LocalDate.of(2025, 12, 10));
        request.setEndDate(LocalDate.of(2025, 12, 13));
        request.getEmployee().setJoiningDate(LocalDate.of(2025, 12, 1).atStartOfDay());
        request.getLeavePolicy().setAccrualRatePerMonth(23.0);
        balance.setYear(2025);
        balance.setAccrued(2.0);
        balance.setLastCalculatedAt(LocalDate.of(2025, 12, 10).atStartOfDay());
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2025))
                .thenReturn(Optional.of(balance));
        var day = new org.tornotron.echno_backend.attendance.Attendance();
        day.setStatus(org.tornotron.echno_backend.attendance.enums.AttendanceStatus.PRESENT);
        when(attendance.findByEmployeeIdAndAttendanceDateBetween(anyLong(), any(), any()))
                .thenReturn(java.util.Collections.nCopies(5, day));
        approveAsSoleApprover();
        assertThat(balance.getAccrued()).isEqualTo(5.0);
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
    }

    @Test
    void approvalIntoAClosedCycleSettlesItsPreviewOpeningFirst() {
        withReconciliation(4);
        request.setStartDate(LocalDate.of(2025, 3, 10));
        request.setEndDate(LocalDate.of(2025, 3, 13));
        request.getEmployee().setJoiningDate(LocalDate.of(2024, 1, 1).atStartOfDay());
        // Last year closed with six unused days, and the policy carries all of them.
        LeaveBalance previous = new LeaveBalance();
        previous.setId(9L);
        previous.setYear(2024);
        previous.setEmployee(request.getEmployee());
        previous.setLeavePolicy(request.getLeavePolicy());
        previous.setLastCalculatedAt(LocalDate.of(2025, 1, 2).atStartOfDay());
        previous.setAccrued(6.0);
        previous.setOpeningBalance(0.0);
        previous.setCarryForwardFromPrevious(0.0);
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2024))
                .thenReturn(Optional.of(previous));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2024))
                .thenReturn(Optional.of(previous));
        // The 2025 row is still the preview opened in December 2024, with nothing carried in.
        balance.setYear(2025);
        balance.setAccrued(0.0);
        balance.setLastCalculatedAt(LocalDate.of(2024, 12, 15).atStartOfDay());
        balance.setLastCalculationMonth(0);
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(20L, 5L, 2025))
                .thenReturn(Optional.of(balance));

        approveAsSoleApprover();

        assertThat(request.getStatus()).isEqualTo(LeaveStatus.APPROVED);
        assertThat(balance.getCarryForwardFromPrevious()).isEqualTo(6.0);
        assertThat(balance.getOpeningBalance()).isEqualTo(6.0);
        org.mockito.Mockito.verify(transactionRepository).save(org.mockito.ArgumentMatchers.<LeaveTransaction>argThat(
                row -> row.getTransactionType() == org.tornotron.echno_backend.leave.enums.TransactionType.CARRY_FORWARD
                        && row.getDays() == 6.0));
    }

    @Test
    void unchangedHoldMustStillBeFundedAtApproval() {
        withReconciliation(4);
        balance.setAccrued(3.29);
        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .isInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class)
                .hasMessageContaining("2.0 days are available");
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.PENDING_APPROVAL);
        assertThat(balance.getPending()).isEqualTo(4);
    }

    @Test
    void aLargerChargeCannotSpendCarryThatExpiresBeforeLeaveStarts() {
        withReconciliation(5);
        balance.setAccrued(5.0);
        balance.setCarryForwardFromPrevious(5.0);
        balance.setOpeningBalance(5.0);
        request.getLeavePolicy().setCarryForwardExpiryMonths(3);
        org.assertj.core.api.Assertions.assertThatThrownBy(this::approveAsSoleApprover)
                .isInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class)
                .hasMessageContaining("4.0 days are available");
        assertThat(request.getStatus()).isEqualTo(LeaveStatus.PENDING_APPROVAL);
    }
}
