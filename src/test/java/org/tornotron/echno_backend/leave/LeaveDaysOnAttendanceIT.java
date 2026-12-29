package org.tornotron.echno_backend.leave;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRegularization;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.attendance.service.AttendanceDayMarker;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.holiday.HolidayService;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.holiday.mapper.HolidayMapperImpl;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.mapper.LeaveCalendarMapper;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * What approving and cancelling a leave does to the attendance rows of its days, against a real
 * CockroachDB: it writes and removes its own LEAVE rows, takes over an absence only the sweep
 * wrote, and never touches a row a person decided.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AttendanceDayMarker.class, WorkingCalendarService.class, HolidayService.class, HolidayMapperImpl.class,
        TenantEntityHelper.class})
class LeaveDaysOnAttendanceIT extends AbstractIntegrationTest {

    /** Friday to Monday, so the leave spans a weekend. */
    private static final LocalDate FRIDAY = LocalDate.of(2026, 9, 4);
    private static final LocalDate MONDAY = LocalDate.of(2026, 9, 7);

    @Autowired private EntityManager em;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private LeaveCalendarRepository calendarRepository;
    @Autowired private LeaveRequestRepository requestRepository;
    @Autowired private AttendanceDayMarker dayMarker;

    private LeaveCalendarService calendar;
    private Organization organization;
    private Employee employee;
    private Project site;
    private Long requestId;

    @BeforeEach
    void anApprovedLeave() {
        AccessFixtures fixtures = new AccessFixtures(em);
        organization = fixtures.organization("Leave days " + System.nanoTime());
        employee = fixtures.employee(organization, "on-leave-" + System.nanoTime());
        site = fixtures.project(organization, "Site");
        site.getEmployees().add(employee);
        LeavePolicy policy = new LeavePolicy();
        policy.setOrganization(organization);
        policy.setLeaveTypeCode("AL");
        policy.setLeaveTypeName("Annual Leave");
        policy.setAnnualQuota(20.0);
        em.persist(policy);
        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber("LR-" + System.nanoTime());
        request.setEmployee(employee);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(FRIDAY);
        request.setEndDate(MONDAY);
        request.setTotalDays(2.0);
        request.setReason("Personal");
        request.setStatus(LeaveStatus.APPROVED);
        em.persist(request);
        em.flush();
        requestId = request.getId();
        TenantContext.setCurrentOrgId(organization.getId());

        calendar = new LeaveCalendarService(calendarRepository, mock(EmployeeRepository.class),
                mock(LeaveCalendarMapper.class), mock(CurrentEmployeeService.class), dayMarker);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void approvingWritesTheWorkingDaysAndCancellingRemovesThem() {
        approve();

        assertThat(rows()).extracting(Attendance::getAttendanceDate)
                .as("the weekend inside the leave has no row").containsExactlyInAnyOrder(FRIDAY, MONDAY);
        assertThat(rows()).allSatisfy(row -> {
            assertThat(row.getStatus()).isEqualTo(AttendanceStatus.LEAVE);
            assertThat(row.getLeaveId()).isEqualTo(requestId);
            assertThat(row.getLeaveType()).isEqualTo("AL");
        });

        cancel();

        assertThat(rows()).isEmpty();
        assertThat(calendarRepository.findByLeaveRequestId(requestId)).isEmpty();
    }

    @Test
    void writingTheSameLeaveAgainKeepsItsRows() {
        approve();
        List<Long> first = rows().stream().map(Attendance::getId).toList();

        approve();

        assertThat(rows()).extracting(Attendance::getId).containsExactlyInAnyOrderElementsOf(first);
    }

    @Test
    void anAbsenceTheSweepGuessedBecomesTheLeaveDay() {
        Long guess = absence(FRIDAY, true).getId();

        approve();

        assertThat(on(FRIDAY)).satisfies(row -> {
            assertThat(row.getId()).isEqualTo(guess);
            assertThat(row.getStatus()).isEqualTo(AttendanceStatus.LEAVE);
            assertThat(row.getAutoMarked()).isFalse();
        });
    }

    @Test
    void anAbsenceAnAdministratorMarkedSurvivesTheLeaveAndItsCancellation() {
        Long marked = absence(FRIDAY, false).getId();

        approve();
        assertStillTheAbsence(marked);

        cancel();
        assertStillTheAbsence(marked);
        assertThat(rows()).as("only the leave's own day went").hasSize(1);
    }

    @Test
    void aDayWithACorrectionWaitingIsLeftAlone() {
        Attendance day = absence(FRIDAY, true);
        AttendanceRegularization correction = AttendanceRegularization.builder()
                .attendance(day)
                .reason("Forgot to clock in")
                .requestedBy("Ravi")
                .organization(organization)
                .build();
        em.persist(correction);
        Long dayId = day.getId();

        approve();
        cancel();

        assertStillTheAbsence(dayId);
        assertThat(em.find(AttendanceRegularization.class, correction.getId())).isNotNull();
    }

    @Test
    void aLeaveDayAnAdministratorThenMarkedAbsentOutlivesTheLeave() {
        approve();
        Attendance friday = on(FRIDAY);
        friday.setStatus(AttendanceStatus.ABSENT);
        Long fridayId = friday.getId();

        cancel();

        assertStillTheAbsence(fridayId);
    }

    private void approve() {
        em.flush();
        em.clear();
        calendar.createCalendarEntries(requestRepository.findById(requestId).orElseThrow());
    }

    private void cancel() {
        em.flush();
        em.clear();
        calendar.releaseLeaveDays(requestRepository.findById(requestId).orElseThrow());
    }

    private void assertStillTheAbsence(Long id) {
        assertThat(on(FRIDAY)).satisfies(row -> {
            assertThat(row.getId()).isEqualTo(id);
            assertThat(row.getStatus()).isEqualTo(AttendanceStatus.ABSENT);
            assertThat(row.getLeaveId()).isNull();
        });
    }

    private Attendance on(LocalDate date) {
        List<Attendance> found = rows().stream().filter(row -> row.getAttendanceDate().equals(date)).toList();
        assertThat(found).hasSize(1);
        return found.get(0);
    }

    private List<Attendance> rows() {
        em.flush();
        em.clear();
        return attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(employee.getId(), FRIDAY, MONDAY);
    }

    private Attendance absence(LocalDate date, boolean autoMarked) {
        Attendance row = Attendance.builder()
                .employeeId(employee.getId())
                .employeeName(employee.getEmployeeName())
                .attendanceDate(date)
                .projectId(site.getId())
                .projectName(site.getProjectName())
                .status(AttendanceStatus.ABSENT)
                .approvalStatus(ApprovalStatus.APPROVED)
                .autoMarked(autoMarked)
                .organization(organization)
                .build();
        em.persist(row);
        em.flush();
        return row;
    }
}
