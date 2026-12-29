package org.tornotron.echno_backend.attendance.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.mock.web.MockMultipartFile;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.AttendanceService;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.ClockEvent;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.attendance.dto.AttendanceClockEventDto;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.attendance.mapper.AttendanceMapper;
import org.tornotron.echno_backend.attendance.validator.ClockEventSequenceValidator;
import org.tornotron.echno_backend.attendance.validator.GeofenceValidator;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.AttendanceSecurityService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.UserContextService;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A photo on a punch added to an open day is filed against that punch's stored id.
 *
 * <p>Needs a real persistence context: the punch is added to a managed record, and what a save
 * does to it then (merge a copy, leaving the original without an id) is Hibernate's behaviour,
 * which a mocked repository does not show. The check-out was refused with "An attachment must be
 * filed against exactly one of a numeric id and a UUID" because of it.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ClockEventPhotoIT extends AbstractIntegrationTest {

    private static final LocalDate THE_DAY = LocalDate.of(2026, 9, 3);
    private static final long EMPLOYEE_ID = 9000L;
    private static final long SITE = 8100L;

    @Autowired
    private AttendanceRepository attendanceRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private final AttachmentService attachmentService = mock(AttachmentService.class);

    private AttendanceService service;
    private Long attendanceId;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        Organization org = new Organization();
        org.setOrganizationName("Photo Org");
        org.setOrganizationAddress("Photo Org address");
        org.setOrganizationEmail("photoorg@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        entityManager.flush();
        TenantContext.setCurrentOrgId(org.getId());

        Attendance day = Attendance.builder()
                .employeeId(EMPLOYEE_ID)
                .employeeName("Ravi Kumar")
                .attendanceDate(THE_DAY)
                .projectId(SITE)
                .projectName("Site")
                .status(AttendanceStatus.PENDING_REGULARIZATION)
                .approvalStatus(ApprovalStatus.PENDING)
                .organization(org)
                .build();
        day.getClockEvents().add(ClockEvent.builder()
                .attendance(day)
                .eventType(ClockEventType.MORNING_CLOCK_IN)
                .eventTimestamp(THE_DAY.atTime(9, 0))
                .projectId(SITE)
                .projectName("Site")
                .organization(org)
                .build());
        entityManager.persist(day);
        entityManager.flush();
        attendanceId = day.getId();
        entityManager.clear();

        OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
        when(organizationRepository.findById(org.getId()))
                .thenReturn(Optional.of(entityManager.getReference(Organization.class, org.getId())));
        AttendanceSettingsService settingsService = mock(AttendanceSettingsService.class);
        when(settingsService.resolveEffectiveSettings(org.getId(), SITE)).thenReturn(
                AttendanceSettings.builder()
                        .photoRequiredOnCheckIn(true)
                        .photoRequiredOnCheckOut(true)
                        .geolocationRequired(false)
                        .checkInOutCycles(1)
                        .build());
        AttendanceSecurityService attendanceSecurity = mock(AttendanceSecurityService.class);
        when(attendanceSecurity.canRecordFor(EMPLOYEE_ID)).thenReturn(true);
        when(attendanceSecurity.isSelfMarking(EMPLOYEE_ID)).thenReturn(true);
        when(attachmentService.uploadAttachment(any(), anyString(), any(), anyString()))
                .thenReturn(new Attachment());

        service = new AttendanceService(attendanceRepository, mock(ShiftTimingRepository.class),
                mock(EmployeeRepository.class), organizationRepository, mock(ProjectRepository.class),
                settingsService, mock(AttendanceCalculationService.class), new ClockEventSequenceValidator(),
                mock(AttendanceMapper.class), attachmentService, mock(FileStorageService.class),
                mock(UserContextService.class),
                new PayloadValidator(Validation.buildDefaultValidatorFactory().getValidator()),
                attendanceSecurity,
                new AttendanceGeofenceService(new GeofenceValidator(), mock(AccessRoleHolders.class)));
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void theCheckOutPhotoIsFiledAgainstTheStoredCheckOut() {
        AttendanceClockEventDto dto = AttendanceClockEventDto.builder()
                .attendanceId(attendanceId)
                .eventType(ClockEventType.EVENING_CLOCK_OUT)
                .eventTimestamp(THE_DAY.atTime(18, 0))
                .build();

        service.recordClockEvent(dto, new MockMultipartFile("photo", "site.jpg", "image/jpeg", new byte[] {1, 2, 3}));

        ArgumentCaptor<Long> filedAgainst = ArgumentCaptor.forClass(Long.class);
        verify(attachmentService).uploadAttachment(
                any(), eq("CLOCK_EVENT_CHECK_OUT"), filedAgainst.capture(), eq("attendance"));
        assertThat(filedAgainst.getValue()).as("the punch is stored before its photo is filed").isNotNull();
        assertThat(entityManager.find(ClockEvent.class, filedAgainst.getValue()).getEventType())
                .isEqualTo(ClockEventType.EVENING_CLOCK_OUT);
        assertThat(entityManager.find(Attendance.class, attendanceId).getClockEvents())
                .as("the flush and the save together add the punch once")
                .hasSize(2);
    }
}
