package org.tornotron.echno_backend.attendance.autoabsent;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceClock;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.AttendanceService;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.ClockEvent;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.attendance.dto.AttendanceCheckInDto;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.attendance.mapper.AttendanceMapper;
import org.tornotron.echno_backend.attendance.service.AttendanceCalculationService;
import org.tornotron.echno_backend.attendance.service.AttendanceDayMarker;
import org.tornotron.echno_backend.attendance.service.AttendanceGeofenceService;
import org.tornotron.echno_backend.attendance.service.AttendanceSettingsService;
import org.tornotron.echno_backend.attendance.service.DueAbsence;
import org.tornotron.echno_backend.attendance.validator.ClockEventSequenceValidator;
import org.tornotron.echno_backend.attendance.validator.GeofenceValidator;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.AttendanceSecurityService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.holiday.Holiday;
import org.tornotron.echno_backend.holiday.HolidayService;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.holiday.mapper.HolidayMapperImpl;
import org.tornotron.echno_backend.leave.LeaveCalendar;
import org.tornotron.echno_backend.leave.LeavePolicy;
import org.tornotron.echno_backend.leave.LeaveRequest;
import org.tornotron.echno_backend.leave.enums.HalfDayType;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.UserContextService;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Who the auto-absent sweep marks, against a real CockroachDB, where the queries that find them and
 * the {@code ON CONFLICT} insert that marks them run.
 *
 * <p>The day is a Monday, so the day before it, which every pass looks at too, is not worked.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AttendanceDayMarker.class, WorkingCalendarService.class, HolidayService.class, HolidayMapperImpl.class,
        TenantEntityHelper.class, TenantScopedJobRunner.class, TransactionalWorkRunner.class,
        TransactionRetryTemplate.class, AutoAbsentSweepIT.Metrics.class})
class AutoAbsentSweepIT extends AbstractIntegrationTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 9, 7);
    /** The shift starts at 09:00 and an absence falls due four hours later. */
    private static final LocalDateTime BEFORE_CUTOFF = MONDAY.atTime(12, 59);
    private static final LocalDateTime AFTER_CUTOFF = MONDAY.atTime(13, 30);

    @TestConfiguration
    static class Metrics {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Autowired private EntityManager em;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private AttendanceSettingsRepository settingsRepository;
    @Autowired private AttendanceDayMarker dayMarker;
    @Autowired private TenantScopedJobRunner jobRunner;
    @Autowired private TransactionRetryTemplate transactions;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private ProjectRepository projectRepository;

    private AccessFixtures fixtures;
    private AutoAbsentSweepProperties properties;
    private AutoAbsentSweep sweep;

    private Organization organization;
    private AttendanceSettings settings;
    private Project site;
    private Employee absent;

    @BeforeEach
    void anOrganizationThatOptedIn() {
        TenantContext.clear();
        fixtures = new AccessFixtures(em);
        properties = new AutoAbsentSweepProperties();
        sweep = new AutoAbsentSweep(settingsRepository, dayMarker, jobRunner, transactions,
                new AttendanceClock(Clock.systemUTC()), properties);

        organization = fixtures.organization("Sweep " + System.nanoTime());
        settings = settingsOf(organization, true);
        site = fixtures.project(organization, "Site");
        absent = assigned("absent", site);
        em.flush();
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void someoneWhoDidNotClockInIsMarkedOnceTheCutoffHasPassed() {
        assertThat(pass(BEFORE_CUTOFF)).isZero();
        assertThat(rowsOf(absent)).isEmpty();

        assertThat(pass(AFTER_CUTOFF)).isEqualTo(1);

        assertThat(rowsOf(absent)).singleElement().satisfies(row -> {
            assertThat(row.getStatus()).isEqualTo(AttendanceStatus.ABSENT);
            assertThat(row.getAutoMarked()).isTrue();
            assertThat(row.getProjectId()).isEqualTo(site.getId());
            assertThat(row.getOrganization().getId()).isEqualTo(organization.getId());
        });
    }

    @Test
    void clockedInPeopleAreSkippedWhicheverProjectTheyClockedInOn() {
        Project elsewhere = fixtures.project(organization, "Elsewhere");
        Employee present = assigned("present", site);
        clockedIn(present, elsewhere);

        assertThat(pass(AFTER_CUTOFF)).as("only the person who did not turn up").isEqualTo(1);

        assertThat(rowsOf(present)).singleElement()
                .satisfies(row -> assertThat(row.getStatus()).isEqualTo(AttendanceStatus.PRESENT));
    }

    @Test
    void peopleOnLeaveAreSkippedOnAWholeDayAndOnAHalf() {
        Employee away = assigned("away", site);
        Employee awayForTheMorning = assigned("away-for-the-morning", site);
        onLeave(away, HalfDayType.FULL_DAY);
        onLeave(awayForTheMorning, HalfDayType.FIRST_HALF);

        assertThat(pass(AFTER_CUTOFF)).isEqualTo(1);

        assertThat(rowsOf(away)).isEmpty();
        assertThat(rowsOf(awayForTheMorning)).as("half-day leave is never marked automatically").isEmpty();
    }

    @Test
    void nobodyIsMarkedOnAHoliday() {
        Holiday holiday = new Holiday();
        holiday.setOrganization(organization);
        holiday.setHolidayDate(MONDAY);
        holiday.setName("Founders' day");
        em.persist(holiday);

        assertThat(pass(AFTER_CUTOFF)).isZero();
        assertThat(rowsOf(absent)).isEmpty();
    }

    @Test
    void someoneOnNoProjectOrNotYetJoinedIsNotMarked() {
        Employee unassigned = fixtures.employee(organization, "unassigned-" + System.nanoTime());
        Employee joinsTomorrow = assigned("joins-tomorrow", site);
        joinsTomorrow.setJoiningDate(MONDAY.plusDays(1).atStartOfDay());

        assertThat(pass(AFTER_CUTOFF)).isEqualTo(1);

        assertThat(rowsOf(unassigned)).isEmpty();
        assertThat(rowsOf(joinsTomorrow)).isEmpty();
    }

    @Test
    void aSecondPassChangesNothing() {
        pass(AFTER_CUTOFF);
        Long first = rowsOf(absent).get(0).getId();

        assertThat(pass(AFTER_CUTOFF)).isZero();
        assertThat(pass(AFTER_CUTOFF.plusMinutes(30))).isZero();

        assertThat(rowsOf(absent)).singleElement().satisfies(row -> assertThat(row.getId()).isEqualTo(first));
    }

    @Test
    void anotherReplicaMarkingFromTheSameReadWritesNothingMore() {
        TenantContext.setCurrentOrgId(organization.getId());
        List<DueAbsence> due = dayMarker.findDueAbsences(AFTER_CUTOFF);

        assertThat(dayMarker.markAbsent(due, AFTER_CUTOFF)).isEqualTo(1);
        assertThat(dayMarker.markAbsent(due, AFTER_CUTOFF)).isZero();
        assertThat(rowsOf(absent)).hasSize(1);
    }

    @Test
    void someoneWhoClocksInAfterTheReadIsNotMarked() {
        TenantContext.setCurrentOrgId(organization.getId());
        List<DueAbsence> due = dayMarker.findDueAbsences(AFTER_CUTOFF);
        assertThat(due).extracting(DueAbsence::employeeId).containsExactly(absent.getId());

        clockedIn(absent, fixtures.project(organization, "Elsewhere"));

        assertThat(dayMarker.markAbsent(due, AFTER_CUTOFF)).isZero();
    }

    @Test
    void everyoneDueIsMarkedWhenThereAreMoreThanOneBatch() {
        assigned("second", site);
        assigned("third", site);
        properties.setBatchSize(2);

        assertThat(pass(AFTER_CUTOFF)).isEqualTo(3);
    }

    @Test
    void anOrganizationThatDidNotOptInIsLeftAlone() {
        Organization other = fixtures.organization("Not opted in " + System.nanoTime());
        settingsOf(other, false);
        Project theirSite = fixtures.project(other, "Their site");
        Employee theirs = fixtures.employee(other, "theirs-" + System.nanoTime());
        theirSite.getEmployees().add(theirs);

        assertThat(pass(AFTER_CUTOFF)).isEqualTo(1);

        assertThat(rowsOf(theirs)).isEmpty();
    }

    @Test
    void aProjectWhoseOwnSettingsDidNotOptInIsLeftAlone() {
        AttendanceSettings own = settingsOf(organization, false);
        own.setProjectId(site.getId());

        assertThat(pass(AFTER_CUTOFF)).isZero();
    }

    @Test
    void aLateClockInReplacesTheAbsenceOnWhicheverProjectItIs() {
        Project elsewhere = fixtures.project(organization, "Elsewhere");
        pass(AFTER_CUTOFF);
        TenantContext.setCurrentOrgId(organization.getId());

        checkIn(absent, elsewhere, MONDAY.atTime(14, 0));

        assertThat(rowsOf(absent)).as("the clock-in alone, with no absence beside it").singleElement()
                .satisfies(row -> {
                    assertThat(row.getProjectId()).isEqualTo(elsewhere.getId());
                    assertThat(row.getAutoMarked()).isFalse();
                    assertThat(row.getClockEvents()).hasSize(1);
                });
    }

    private int pass(LocalDateTime now) {
        em.flush();
        em.clear();
        return sweep.runPass(now);
    }

    private List<Attendance> rowsOf(Employee person) {
        em.flush();
        em.clear();
        return attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(
                person.getId(), MONDAY.minusDays(1), MONDAY);
    }

    private Employee assigned(String name, Project project) {
        Employee person = fixtures.employee(organization, name + "-" + System.nanoTime());
        em.find(Project.class, project.getId()).getEmployees().add(person);
        return person;
    }

    private AttendanceSettings settingsOf(Organization owner, boolean marksAbsences) {
        ShiftTiming shift = ShiftTiming.builder()
                .shiftName("General " + System.nanoTime())
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(18, 0))
                .lunchBreakStart(LocalTime.of(13, 0))
                .lunchBreakEnd(LocalTime.of(14, 0))
                .organization(owner)
                .build();
        em.persist(shift);
        AttendanceSettings created = AttendanceSettings.builder()
                .organization(owner)
                .settingName("Default")
                .photoRequiredOnCheckIn(false)
                .geolocationRequired(false)
                .autoMarkAbsentEnabled(marksAbsences)
                .defaultShiftTiming(shift)
                .build();
        em.persist(created);
        return created;
    }

    private void clockedIn(Employee person, Project project) {
        Attendance day = Attendance.builder()
                .employeeId(person.getId())
                .employeeName(person.getEmployeeName())
                .attendanceDate(MONDAY)
                .projectId(project.getId())
                .projectName(project.getProjectName())
                .status(AttendanceStatus.PRESENT)
                .approvalStatus(ApprovalStatus.PENDING)
                .organization(organization)
                .build();
        day.getClockEvents().add(ClockEvent.builder()
                .attendance(day)
                .eventType(ClockEventType.MORNING_CLOCK_IN)
                .eventTimestamp(MONDAY.atTime(9, 5))
                .projectId(project.getId())
                .projectName(project.getProjectName())
                .organization(organization)
                .build());
        em.persist(day);
        em.flush();
    }

    private void onLeave(Employee person, HalfDayType dayType) {
        LeavePolicy policy = new LeavePolicy();
        policy.setOrganization(organization);
        policy.setLeaveTypeCode("AL" + System.nanoTime() % 1_000_000);
        policy.setLeaveTypeName("Annual Leave");
        policy.setAnnualQuota(20.0);
        em.persist(policy);
        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber("LR-" + System.nanoTime());
        request.setEmployee(person);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(MONDAY);
        request.setEndDate(MONDAY);
        request.setTotalDays(1.0);
        request.setReason("Personal");
        request.setStatus(LeaveStatus.APPROVED);
        em.persist(request);
        LeaveCalendar day = new LeaveCalendar();
        day.setOrganization(organization);
        day.setEmployee(person);
        day.setLeaveRequest(request);
        day.setLeaveDate(MONDAY);
        day.setDayType(dayType);
        day.setLeaveTypeCode(policy.getLeaveTypeCode());
        day.setLeaveTypeName(policy.getLeaveTypeName());
        day.setEmployeeName(person.getEmployeeName());
        em.persist(day);
    }

    /** The real check-in, with only what stands around the attendance rows mocked. */
    private void checkIn(Employee person, Project project, LocalDateTime at) {
        AttendanceSettingsService settingsService = mock(AttendanceSettingsService.class);
        when(settingsService.resolveEffectiveSettings(organization.getId(), project.getId()))
                .thenReturn(em.find(AttendanceSettings.class, settings.getId()));
        AttendanceSecurityService security = mock(AttendanceSecurityService.class);
        when(security.canRecordFor(person.getId())).thenReturn(true);
        when(security.isSelfMarking(person.getId())).thenReturn(true);
        AttendanceService service = new AttendanceService(attendanceRepository, mock(ShiftTimingRepository.class),
                employeeRepository, organizationRepository, projectRepository, settingsService,
                mock(AttendanceCalculationService.class), new ClockEventSequenceValidator(),
                mock(AttendanceMapper.class), mock(AttachmentService.class), mock(FileStorageService.class),
                mock(UserContextService.class),
                new PayloadValidator(Validation.buildDefaultValidatorFactory().getValidator()), security,
                new AttendanceGeofenceService(new GeofenceValidator(), mock(AccessRoleHolders.class)));

        AttendanceCheckInDto dto = AttendanceCheckInDto.builder()
                .employeeId(person.getId())
                .projectId(project.getId())
                .eventTimestamp(at)
                .build();
        service.checkIn(dto, null);
    }
}
