package org.tornotron.echno_backend.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.leave.enums.ApprovalAction;
import org.tornotron.echno_backend.leave.enums.NotificationType;
import org.tornotron.echno_backend.leave.mapper.NotificationMapper;
import org.tornotron.echno_backend.organization.Organization;

/**
 * Nobody who has left the organization is told about its work. Role holders and approval chains are
 * read without looking at status, so the gate has to sit where every notification is saved.
 */
class NotificationRecipientStatusTest {

    private static final NotificationDraft DRAFT = new NotificationDraft(
            NotificationType.MATERIAL_LOW_STOCK, "Low stock", "Cement is low", "MATERIAL", 7L, "/materials/7");

    private NotificationRepository repository;
    private NotificationService service;
    private final List<Notification> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        when(repository.save(any(Notification.class))).thenAnswer(call -> {
            Notification notification = call.getArgument(0);
            saved.add(notification);
            return notification;
        });
        service = new NotificationService(repository, mock(EmployeeRepository.class),
                mock(NotificationMapper.class), mock(CurrentEmployeeService.class));
    }

    @ParameterizedTest
    @EnumSource(value = EmployeeStatus.class, names = {"active", "onLeave", "probation"})
    void someoneWhoStillWorksHereIsTold(EmployeeStatus status) {
        assertThat(service.deliver(employee(1L, status), DRAFT)).isPresent();
        assertThat(saved).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(value = EmployeeStatus.class, names = {"inactive", "terminated", "resigned", "suspended"})
    void someoneWhoHasLeftIsNotTold(EmployeeStatus status) {
        assertThat(service.deliver(employee(1L, status), DRAFT)).isEmpty();
        verify(repository, never()).save(any(Notification.class));
    }

    @Test
    void aRecordWithNoStatusIsNotTold() {
        assertThat(service.deliver(employee(1L, null), DRAFT)).isEmpty();
        verify(repository, never()).save(any(Notification.class));
    }

    @Test
    void aFanOutLeavesOutOnlyThoseWhoHaveLeft() {
        List<Notification> sent = service.deliverToAll(Arrays.asList(
                employee(1L, EmployeeStatus.active),
                employee(2L, EmployeeStatus.terminated),
                employee(3L, EmployeeStatus.onLeave),
                employee(4L, EmployeeStatus.resigned)), DRAFT);

        assertThat(sent).extracting(notification -> notification.getRecipient().getId()).containsExactly(1L, 3L);
    }

    @Test
    void aLeaveApproverWhoHasLeftIsNotAskedToApprove() {
        service.sendApprovalRequiredNotification(leaveRequest(employee(1L, EmployeeStatus.active)),
                employee(2L, EmployeeStatus.terminated));

        verify(repository, never()).save(any(Notification.class));
    }

    @Test
    void aDecisionStillReachesAnApplicantWhoIsOnLeave() {
        service.sendLeaveDecisionNotification(leaveRequest(employee(1L, EmployeeStatus.onLeave)),
                ApprovalAction.APPROVED);

        assertThat(saved).singleElement().satisfies(n -> assertThat(n.getRecipient().getId()).isEqualTo(1L));
    }

    private static Employee employee(Long id, EmployeeStatus status) {
        Employee employee = new Employee();
        employee.setId(id);
        employee.setEmployeeName("Employee " + id);
        employee.setStatus(status);
        employee.setOrganization(new Organization());
        return employee;
    }

    private static LeaveRequest leaveRequest(Employee applicant) {
        LeavePolicy policy = new LeavePolicy();
        policy.setLeaveTypeName("Casual");
        LeaveRequest request = new LeaveRequest();
        request.setId(9L);
        request.setEmployee(applicant);
        request.setLeavePolicy(policy);
        request.setRequestNumber("LR-9");
        request.setStartDate(LocalDate.of(2026, 12, 1));
        request.setEndDate(LocalDate.of(2026, 12, 2));
        return request;
    }
}
