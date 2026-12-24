package org.tornotron.echno_backend.organization;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.attendance.service.AttendanceDefaultsSeeder;
import org.tornotron.echno_backend.common.startup.StartupTask;
import org.tornotron.echno_backend.common.startup.StartupTaskState;
import org.tornotron.echno_backend.organization.OrganizationDefaultsBackfill.Result;
import org.tornotron.echno_backend.organization.OrganizationOnboardingSeeder.Default;

import java.util.List;

/**
 * Seeds the default attendance settings and shift ({@link AttendanceDefaultsSeeder}) into every
 * organization that has no attendance settings at all. Onboarding did not create them at first, so in
 * every organization made before it did, each check-in was refused with "No attendance settings are
 * configured" until an administrator set them up by hand.
 *
 * <p>Separate from {@link OrganizationDefaultsBackfill}, which has already finished in the running
 * environments and never runs again there, so a kind of default added to it now would reach nobody.
 * The seeding itself is that class's, one transaction for each organization.
 *
 * <p>Only an organization with no settings row of any kind, its own or a project's, active or not, is
 * touched. Like the other backfill it runs until one run finishes with nothing failed, then never
 * again, so an organization that later removes its settings on purpose does not get them back.
 */
@Slf4j
@Component
@Order(AttendanceDefaultsBackfill.ORDER)
public class AttendanceDefaultsBackfill implements StartupTask {

    public static final String NAME = "organization-attendance-defaults-backfill";
    static final int ORDER = OrganizationDefaultsBackfill.ORDER + 10;

    private final JdbcTemplate jdbc;
    private final OrganizationDefaultsBackfill defaults;
    private final StartupTaskState state;

    public AttendanceDefaultsBackfill(JdbcTemplate jdbc, OrganizationDefaultsBackfill defaults, StartupTaskState state) {
        this.jdbc = jdbc;
        this.defaults = defaults;
        this.state = state;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void run() {
        if (state.hasCompleted(NAME)) {
            return;
        }
        Result result = defaults.backfill(
                jdbc.queryForList("SELECT id FROM organization ORDER BY id", Long.class),
                List.of(Default.ATTENDANCE_SETTINGS));
        log.info("Seeded the default attendance settings into {} organizations that had none: {}",
                result.filled().size(), result.filled().keySet());
        if (!result.failed().isEmpty()) {
            throw new IllegalStateException(
                    "Default attendance settings not seeded for organizations " + result.failed().keySet());
        }
    }
}
