package org.tornotron.echno_backend.attendance;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.tornotron.echno_backend.attendance.dto.AttendanceStatsDto;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDate;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The attendance figures (#1273), against a real CockroachDB.
 *
 * <p>The web page used to count present, late, absent and the rest from the page of rows it had
 * loaded, while the total came from the server, so a day with more records than one page showed
 * too few present and too low a rate. Here the day holds three pages' worth of records, and the
 * figures must cover all of them, agree with the listing's total under every filter, and leave out
 * another organization's records on the same project id and day.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AttendanceStatsIT extends AbstractIntegrationTest {

    @Autowired
    private AttendanceRepository attendanceRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private static final LocalDate THE_DAY = LocalDate.of(2026, 9, 3);
    private static final long SITE = 8300L;
    private static final int PAGE = 20;

    private long nextEmployeeId;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        disableOrgFilter();
        nextEmployeeId = 19000L;

        Organization org = persistOrganization("Stats Org");
        Organization other = persistOrganization("Other Stats Org");
        entityManager.flush();

        // Sixty records on the day, three pages of twenty.
        for (int i = 0; i < 45; i++) {
            persist(org, SITE, THE_DAY, AttendanceStatus.PRESENT, ApprovalStatus.PENDING, i < 3, 480);
        }
        for (int i = 0; i < 5; i++) {
            persist(org, SITE, THE_DAY, AttendanceStatus.OVERTIME, ApprovalStatus.PENDING, false, 600);
        }
        for (int i = 0; i < 4; i++) {
            persist(org, SITE, THE_DAY, AttendanceStatus.LATE, ApprovalStatus.PENDING, false, 420);
        }
        for (int i = 0; i < 2; i++) {
            persist(org, SITE, THE_DAY, AttendanceStatus.HALF_DAY, ApprovalStatus.PENDING, false, 240);
        }
        for (int i = 0; i < 4; i++) {
            persist(org, SITE, THE_DAY, AttendanceStatus.ABSENT, ApprovalStatus.APPROVED, false, 0);
        }

        // Neighbours that must never be counted: the next day, another site, and another
        // organization on the same project id and day.
        persist(org, SITE, THE_DAY.plusDays(1), AttendanceStatus.PRESENT, ApprovalStatus.PENDING, false, 480);
        persist(org, SITE + 1, THE_DAY, AttendanceStatus.PRESENT, ApprovalStatus.PENDING, false, 480);
        for (int i = 0; i < 7; i++) {
            persist(other, SITE, THE_DAY, AttendanceStatus.ABSENT, ApprovalStatus.PENDING, false, 0);
        }

        entityManager.flush();
        entityManager.clear();
        enableOrgFilter(org.getId());
    }

    @AfterEach
    void cleanup() {
        disableOrgFilter();
        TenantContext.clear();
    }

    @Test
    void theFiguresCoverEveryPageOfTheDay() {
        Page<Attendance> firstPage = listing(null, null, null);
        assertThat(firstPage.getContent()).hasSize(PAGE);

        AttendanceStatsDto stats = figures(null, null, null);

        assertThat(stats.total()).isEqualTo(firstPage.getTotalElements()).isEqualTo(60);
        assertThat(stats.present()).as("present and overtime, over all three pages").isEqualTo(50);
        assertThat(stats.byStatus())
                .containsEntry("PRESENT", 45L)
                .containsEntry("OVERTIME", 5L)
                .containsEntry("LATE", 4L)
                .containsEntry("HALF_DAY", 2L)
                .containsEntry("ABSENT", 4L)
                .containsEntry("LEAVE", 0L)
                .hasSize(AttendanceStatus.values().length);
        assertThat(stats.pendingApproval()).isEqualTo(56);
        // (50 present + 4 late + half of 2 half days) / 60
        assertThat(stats.attendanceRate()).isEqualTo(91.7);
        // (45 x 480 + 5 x 600 + 4 x 420 + 2 x 240 + 4 x 0) minutes over 60 records, in hours
        assertThat(stats.averageWorkHours()).isEqualTo(7.4);
    }

    @Test
    void theFiguresAgreeWithTheListingUnderEveryFilter() {
        Object[][] filters = {
                {ApprovalStatus.PENDING, null, null},
                {ApprovalStatus.APPROVED, null, null},
                {null, true, null},
                {null, false, null},
                {ApprovalStatus.PENDING, true, null},
                {null, null, "%employee 1901%"},
                {ApprovalStatus.REJECTED, null, null},
        };
        for (Object[] filter : filters) {
            ApprovalStatus approval = (ApprovalStatus) filter[0];
            Boolean held = (Boolean) filter[1];
            String search = (String) filter[2];

            AttendanceStatsDto stats = figures(approval, held, search);

            assertThat(stats.total()).as("total for %s", Arrays.toString(filter))
                    .isEqualTo(listing(approval, held, search).getTotalElements());
            assertThat(stats.byStatus().values().stream().mapToLong(Long::longValue).sum())
                    .as("the breakdown adds up to the total for %s", Arrays.toString(filter))
                    .isEqualTo(stats.total());
        }
    }

    @Test
    void aDayWithNoRecordsHasNoRateAndNoAverage() {
        AttendanceStatsDto stats = AttendanceService.figuresFrom(attendanceRepository.countWithFilters(
                SITE, THE_DAY.minusDays(1), null, null, null, null));

        assertThat(stats.total()).isZero();
        assertThat(stats.attendanceRate()).isNull();
        assertThat(stats.averageWorkHours()).isNull();
        assertThat(stats.byStatus()).hasSize(AttendanceStatus.values().length).allSatisfy((k, v) -> assertThat(v).isZero());
    }

    private AttendanceStatsDto figures(ApprovalStatus approvalStatus, Boolean requiresApproval, String search) {
        return AttendanceService.figuresFrom(attendanceRepository.countWithFilters(
                SITE, THE_DAY, null, approvalStatus, requiresApproval, search));
    }

    private Page<Attendance> listing(ApprovalStatus approvalStatus, Boolean requiresApproval, String search) {
        return attendanceRepository.findWithFilters(SITE, THE_DAY, null, approvalStatus, requiresApproval, search,
                PageRequest.of(0, PAGE, Sort.by("employeeName")));
    }

    private void persist(Organization org, long projectId, LocalDate date, AttendanceStatus status,
                         ApprovalStatus approvalStatus, boolean held, int workMinutes) {
        long employeeId = nextEmployeeId++;
        Attendance attendance = Attendance.builder()
                .employeeId(employeeId)
                .employeeName("Employee " + employeeId)
                .attendanceDate(date)
                .projectId(projectId)
                .projectName("Site " + projectId)
                .status(status)
                .approvalStatus(approvalStatus)
                .requiresGeofenceApproval(held)
                .totalWorkMinutes(workMinutes)
                .organization(org)
                .build();
        entityManager.persist(attendance);
    }

    private Organization persistOrganization(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress(name + " address");
        org.setOrganizationEmail(name.replace(" ", "").toLowerCase() + "@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }

    private void enableOrgFilter(Long organizationId) {
        entityManager.unwrap(Session.class)
                .enableFilter("orgFilter")
                .setParameter("organizationId", organizationId);
    }

    private void disableOrgFilter() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
    }
}
