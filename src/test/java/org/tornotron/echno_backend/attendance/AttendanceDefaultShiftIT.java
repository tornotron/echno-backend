package org.tornotron.echno_backend.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.attendance.service.AttendanceSettingsService;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;

/**
 * The organization-wide default shift, the last fallback when the employee and the project's
 * settings name none. It is only ever the organization's own.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AttendanceDefaultShiftIT extends AbstractIntegrationTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private AttendanceSettingsRepository settingsRepository;

    @Test
    void theOrganizationDefaultIsNeverAnotherOrganizationsShift() {
        AccessFixtures fixtures = new AccessFixtures(em);
        Organization mine = fixtures.organization("Shift mine " + System.nanoTime());
        Organization theirs = fixtures.organization("Shift theirs " + System.nanoTime());
        ShiftTiming theirShift = shift(theirs);
        settings(theirs, null, theirShift);
        settings(mine, fixtures.project(mine, "Site").getId(), null);
        AttendanceSettingsService service =
                new AttendanceSettingsService(settingsRepository, null, null, null);
        em.flush();

        assertThat(service.organizationDefaultShift(mine.getId()))
                .as("no organization-wide settings of my own").isNull();

        AttendanceSettings orgWide = settings(mine, null, null);
        em.flush();
        assertThat(service.organizationDefaultShift(mine.getId()))
                .as("my organization-wide settings name no shift").isNull();

        ShiftTiming myShift = shift(mine);
        orgWide.setDefaultShiftTiming(myShift);
        em.flush();
        assertThat(service.organizationDefaultShift(mine.getId()).getId()).isEqualTo(myShift.getId());
        assertThat(service.organizationDefaultShift(theirs.getId()).getId()).isEqualTo(theirShift.getId());
    }

    private ShiftTiming shift(Organization org) {
        ShiftTiming shift = ShiftTiming.builder()
                .shiftName("General")
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(18, 0))
                .lunchBreakStart(LocalTime.of(13, 0))
                .lunchBreakEnd(LocalTime.of(14, 0))
                .organization(org)
                .build();
        em.persist(shift);
        return shift;
    }

    private AttendanceSettings settings(Organization org, Long projectId, ShiftTiming defaultShift) {
        AttendanceSettings settings = AttendanceSettings.builder()
                .organization(org)
                .projectId(projectId)
                .settingName("Settings")
                .defaultShiftTiming(defaultShift)
                .build();
        em.persist(settings);
        return settings;
    }
}
