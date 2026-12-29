package org.tornotron.echno_backend.people;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceClock;
import org.tornotron.echno_backend.attendance.ClockEvent;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.holiday.HolidayService;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.holiday.mapper.HolidayMapperImpl;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.people.dto.DashboardScope;
import org.tornotron.echno_backend.people.dto.PeopleDashboardDto;
import org.tornotron.echno_backend.people.dto.SectionAccess;
import org.tornotron.echno_backend.people.service.PeopleDashboardService;
import org.tornotron.echno_backend.project.Project;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Whose figures the People dashboard counts, decided by the real access engine through the seeded
 * starting roles, against a real CockroachDB.
 *
 * <p>The organization has two sites, and a second organization has people clocked in on the same
 * day. The Hibernate organization filter is off here, so what keeps the second organization out is
 * the organization id each query carries.
 */
@Import({PeopleDashboardService.class, PeopleDashboardAccess.class, AccessGuard.class, WorkingCalendarService.class,
        HolidayService.class, HolidayMapperImpl.class, TenantEntityHelper.class, PeopleDashboardIT.FixedDay.class})
class PeopleDashboardIT extends RoleAssignmentITSupport {

    private static final LocalDate WEDNESDAY = LocalDate.of(2026, 9, 9);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @TestConfiguration
    static class FixedDay {
        @Bean
        AttendanceClock attendanceClock() {
            return new AttendanceClock(Clock.fixed(WEDNESDAY.atTime(15, 0).atZone(INDIA).toInstant(), INDIA));
        }
    }

    @Autowired
    private PeopleDashboardService dashboard;

    private Employee manager;
    private Employee administrator;
    private Employee bystander;

    @BeforeEach
    void twoSitesAndAnotherOrganization() {
        reconciler.ensureStartingRoles(organization.getId());
        manager = employee("manager");
        administrator = employee("administrator");
        bystander = employee("bystander");
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        assignments.assignOrgRoleAsSystem(administrator.getId(), OrgRole.HR_ADMIN);

        // The manager's site: themselves, someone present and someone absent.
        Project theirs = fixtures.project(organization, "Theirs");
        Employee present = employee("present");
        theirs.getEmployees().add(manager);
        theirs.getEmployees().add(present);
        theirs.getEmployees().add(employee("absent"));
        clockIn(organization, present, theirs);

        // Another site of the same organization: two more people present, one of whom is also on
        // the manager's project, where they did not clock in.
        Project another = fixtures.project(organization, "Another");
        Employee elsewhere = employee("elsewhere");
        Employee onBoth = employee("on-both");
        another.getEmployees().add(elsewhere);
        another.getEmployees().add(onBoth);
        theirs.getEmployees().add(onBoth);
        clockIn(organization, elsewhere, another);
        clockIn(organization, onBoth, another);

        Organization stranger = fixtures.organization("Stranger " + System.nanoTime());
        Project strangerSite = fixtures.project(stranger, "Stranger site");
        for (int i = 0; i < 4; i++) {
            Employee outsider = fixtures.employee(stranger, "outsider-" + i + "-" + System.nanoTime());
            strangerSite.getEmployees().add(outsider);
            clockIn(stranger, outsider, strangerSite);
        }
        flush();
    }

    @Test
    void aProjectManagerSeesOnlyTheirProjects() {
        signInAs(manager);

        PeopleDashboardDto figures = dashboard.dashboard(null);

        assertThat(figures.scope()).isEqualTo(DashboardScope.ASSIGNED_PROJECTS);
        assertThat(figures.headcount().access()).isEqualTo(SectionAccess.DENIED);
        assertThat(figures.headcount().total()).isNull();
        assertThat(figures.attendance().today().expected()).as("the four people on their project").isEqualTo(4);
        assertThat(figures.attendance().today().present())
                .as("one clock-in there; the ones at the other site are not theirs to see").isEqualTo(1);
        assertThat(figures.onSite().onSite()).isEqualTo(1);
    }

    @Test
    void anHrAdminSeesTheWholeOrganizationAndNothingOfAnother() {
        signInAs(administrator);

        PeopleDashboardDto figures = dashboard.dashboard(null);

        assertThat(figures.scope()).isEqualTo(DashboardScope.ORGANIZATION);
        assertThat(figures.headcount().total()).as("this organization's seven people, not the other's four").isEqualTo(7);
        assertThat(figures.attendance().today().expected()).isEqualTo(7);
        assertThat(figures.attendance().today().present()).isEqualTo(3);
        assertThat(figures.onSite().onSite()).isEqualTo(3);
    }

    @Test
    void anEmployeeWithoutTheGrantSeesOnlyTheirOwnApprovals() {
        signInAs(bystander);

        PeopleDashboardDto figures = dashboard.dashboard(null);

        assertThat(figures.scope()).isEqualTo(DashboardScope.NONE);
        assertThat(figures.headcount().access()).isEqualTo(SectionAccess.DENIED);
        assertThat(figures.onSite().access()).isEqualTo(SectionAccess.DENIED);
        assertThat(figures.attendance().access()).isEqualTo(SectionAccess.DENIED);
        assertThat(figures.pendingLeaveApprovals().access()).isEqualTo(SectionAccess.GRANTED);
        assertThat(figures.pendingLeaveApprovals().count()).isZero();
    }

    @Test
    void aFutureDateIsRefused() {
        signInAs(administrator);

        assertThatThrownBy(() -> dashboard.dashboard(WEDNESDAY.plusDays(1)))
                .isInstanceOf(InvalidRequestException.class);
    }

    private void clockIn(Organization owner, Employee person, Project project) {
        Attendance day = Attendance.builder()
                .employeeId(person.getId())
                .employeeName(person.getEmployeeName())
                .attendanceDate(WEDNESDAY)
                .projectId(project.getId())
                .projectName(project.getProjectName())
                .status(AttendanceStatus.PENDING_REGULARIZATION)
                .approvalStatus(ApprovalStatus.PENDING)
                .organization(owner)
                .build();
        day.getClockEvents().add(ClockEvent.builder()
                .attendance(day)
                .eventType(ClockEventType.MORNING_CLOCK_IN)
                .eventTimestamp(WEDNESDAY.atTime(LocalTime.of(9, 0)))
                .projectId(project.getId())
                .projectName(project.getProjectName())
                .organization(owner)
                .build());
        em.persist(day);
    }
}
