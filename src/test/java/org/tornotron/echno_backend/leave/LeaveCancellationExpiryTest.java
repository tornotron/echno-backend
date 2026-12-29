package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.leave.mapper.LeaveRequestMapper;
import org.tornotron.echno_backend.organization.Organization;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Cancelling approved leave in a closed cycle gives back the carried credit that leave had
 * consumed before the expiry date, so that credit expires too (#1120).
 *
 * <p>A closed cycle is never reconciled on read, so unless the cancellation rebuilds the expiry
 * itself the row keeps an opening that counts the cancelled days as having used the carry.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveCancellationExpiryTest {

    private static final Long ORG_ID = 100L;
    private static final Long EMPLOYEE_ID = 7L;
    private static final Long POLICY_ID = 3L;
    private static final Long REQUEST_ID = 42L;
    private static final int YEAR = 2025;
    private static final LocalDate EXPIRY = LocalDate.of(YEAR, 4, 1);

    @Mock private LeaveRequestRepository requestRepository;
    @Mock private DocumentNumberAllocator documentNumberAllocator;
    @Mock private LeavePolicyRepository policyRepository;
    @Mock private LeaveBalanceRepository balanceRepository;
    @Mock private LeaveTransactionRepository transactionRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private LeaveApprovalService approvalService;
    @Mock private LeaveRequestValidator leaveRequestValidator;
    @Mock private LeaveRequestMapper leaveRequestMapper;
    @Mock private LeaveAccess leaveAccess;
    @Mock private CurrentEmployeeService currentEmployeeService;
    @Mock private TransactionRetryTemplate retryTemplate;
    @Mock private LeaveCalendarService calendarService;
    @Mock private LeaveRequestDocumentService documentService;

    private LeaveRequest request;
    private LeaveBalance balance;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(ORG_ID);
        Organization organization = new Organization();
        organization.setId(ORG_ID);
        Employee employee = new Employee();
        employee.setId(EMPLOYEE_ID);
        employee.setOrganization(organization);
        employee.setJoiningDate(LocalDate.of(YEAR - 3, 1, 10).atStartOfDay());
        LeavePolicy policy = new LeavePolicy();
        policy.setId(POLICY_ID);
        policy.setCarryForwardLimit(5.0);
        policy.setCarryForwardExpiryMonths(3);

        // Two days in March drew on the five carried days, so three expired on 1 April.
        request = new LeaveRequest();
        request.setId(REQUEST_ID);
        request.setEmployee(employee);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(LocalDate.of(YEAR, 3, 10));
        request.setEndDate(LocalDate.of(YEAR, 3, 11));
        request.setTotalDays(2.0);
        request.setStatus(LeaveStatus.APPROVED);

        balance = new LeaveBalance();
        balance.setId(11L);
        balance.setEmployee(employee);
        balance.setOrganization(organization);
        balance.setLeavePolicy(policy);
        balance.setYear(YEAR);
        balance.setCarryForwardFromPrevious(5.0);
        balance.setOpeningBalance(2.0);
        balance.setCarryForwardExpiryDate(EXPIRY);
        balance.setAccrued(12.0);
        balance.setUsed(2.0);
        balance.setPending(0.0);
        balance.setLastCalculatedAt(LocalDate.of(YEAR + 1, 1, 2).atStartOfDay());

        when(leaveAccess.allowsFor(anyString(), eq(EMPLOYEE_ID))).thenReturn(true);
        when(requestRepository.findByIdAndOrganization_Id(REQUEST_ID, ORG_ID)).thenReturn(Optional.of(request));
        when(requestRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(EMPLOYEE_ID, POLICY_ID, YEAR))
                .thenReturn(Optional.of(balance));
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(EMPLOYEE_ID, POLICY_ID, YEAR))
                .thenReturn(Optional.of(balance));
        when(transactionRepository.sumDaysByBalanceAndType(11L, TransactionType.EXPIRY)).thenReturn(-3.0);
        // With the March leave cancelled, no approved leave starts before the expiry date.
        when(requestRepository.sumDaysStartingBefore(eq(EMPLOYEE_ID), eq(POLICY_ID), eq(YEAR), eq(EXPIRY),
                any(), any())).thenReturn(0.0);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private LeaveRequestService service(LeaveCarryService carry) {
        return new LeaveRequestService(requestRepository, documentNumberAllocator, policyRepository,
                balanceRepository, employeeRepository, approvalService, leaveRequestValidator,
                leaveRequestMapper, leaveAccess, currentEmployeeService, retryTemplate, carry,
                calendarService, documentService);
    }

    private LeaveCarryService enabled() {
        Clock clock = Clock.fixed(LocalDate.of(YEAR + 1, 6, 1).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault());
        return new LeaveCarryService(balanceRepository, transactionRepository, requestRepository, true,
                LocalDate.of(YEAR, 1, 1), clock);
    }

    @Test
    void cancellingAfterTheCycleClosedExpiresTheCarryTheLeaveHadUsed() {
        service(enabled()).cancelRequest(REQUEST_ID, "plans changed");

        assertThat(balance.getUsed()).isZero();
        assertThat(balance.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(balance.getOpeningBalance()).isZero();
        verify(transactionRepository).save(argThat(row -> row.getTransactionType() == TransactionType.EXPIRY
                && row.getDays() == -2.0));
        verify(balanceRepository).lockByEmployeeIdAndLeavePolicyIdAndYear(EMPLOYEE_ID, POLICY_ID, YEAR);
    }

    @Test
    void cancellingAnApprovedLeaveTakesItsDaysOffTheCalendarAndAttendance() {
        service(LeaveCarryService.disabled()).cancelRequest(REQUEST_ID, "plans changed");

        verify(calendarService).releaseLeaveDays(request);
    }

    @Test
    void switchedOffACancellationOnlyRestoresTheUsedDays() {
        service(LeaveCarryService.disabled()).cancelRequest(REQUEST_ID, "plans changed");

        assertThat(balance.getUsed()).isZero();
        assertThat(balance.getOpeningBalance()).isEqualTo(2.0);
        verify(transactionRepository, never()).save(any());
        verify(balanceRepository, never()).lockByEmployeeIdAndLeavePolicyIdAndYear(anyLong(), anyLong(), anyInt());
        verify(balanceRepository).save(balance);
    }
}
