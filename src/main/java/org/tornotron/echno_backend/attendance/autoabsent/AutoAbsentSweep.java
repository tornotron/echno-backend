package org.tornotron.echno_backend.attendance.autoabsent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.attendance.AttendanceClock;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.service.AttendanceDayMarker;
import org.tornotron.echno_backend.attendance.service.DueAbsence;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.multitenancy.WithoutTenant;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Marks absent the employees who were expected at work and did not clock in, once their shift
 * start plus the attendance settings' {@code autoMarkAbsentAfterHours} has passed. Only for
 * organizations that opted in with {@code autoMarkAbsentEnabled} on those settings.
 *
 * <p>What counts as expected, which project the row goes on, and how a late clock-in replaces
 * the row are {@link AttendanceDayMarker}'s business; this class finds the organizations and runs
 * one pass for each under its own tenant. A pass reads who is due in one transaction, then marks
 * them a few at a time, each batch in a transaction of its own that starts over when a clock-in
 * lands in the middle of it.
 *
 * <p>{@code @Scheduled} elects no leader, so on N replicas the pass runs N times. That is safe:
 * the row is written with {@code ON CONFLICT DO NOTHING} on the employee, date and project, so
 * the second replica's write finds the first's and does nothing.
 *
 * <p>The current time comes from {@link AttendanceClock} and is handed down; nothing compares a
 * stored timestamp with the database's {@code now()}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "echno.attendance.auto-absent.enabled", havingValue = "true")
public class AutoAbsentSweep {

    private final AttendanceSettingsRepository settingsRepository;
    private final AttendanceDayMarker dayMarker;
    private final TenantScopedJobRunner tenantScopedJobRunner;
    private final TransactionRetryTemplate transactions;
    private final AttendanceClock clock;
    private final AutoAbsentSweepProperties properties;

    public AutoAbsentSweep(AttendanceSettingsRepository settingsRepository,
                           AttendanceDayMarker dayMarker,
                           TenantScopedJobRunner tenantScopedJobRunner,
                           TransactionRetryTemplate transactions,
                           AttendanceClock clock,
                           AutoAbsentSweepProperties properties) {
        this.settingsRepository = settingsRepository;
        this.dayMarker = dayMarker;
        this.tenantScopedJobRunner = tenantScopedJobRunner;
        this.transactions = transactions;
        this.clock = clock;
        this.properties = properties;
    }

    /**
     * One pass. Nothing here throws: Spring stops rescheduling a {@code @Scheduled} method that
     * throws, and a sweep that silently stopped is worse than one bad pass.
     */
    @Scheduled(cron = "${echno.attendance.auto-absent.cron:0 */30 * * * *}",
            zone = "${echno.attendance.zone:Asia/Kolkata}")
    @WithoutTenant("The auto-absent sweep belongs to no organization: it exists to find which "
            + "organizations opted in to it, reads their ids and nothing else at that level, "
            + "and establishes a tenant per organization before reading an employee or a day")
    public void sweep() {
        try {
            runPass(clock.now());
        } catch (Exception e) {
            log.error("Auto-absent sweep pass failed: {}", e.getMessage(), e);
        }
    }

    /**
     * One pass over every organization that opted in, at the given wall time.
     *
     * @return How many absences were written, for the log line.
     */
    public int runPass(LocalDateTime now) {
        List<Long> organizations = settingsRepository.findOrganizationIdsWithAutoAbsentEnabled();
        int marked = 0;
        int failed = 0;
        for (Long orgId : organizations) {
            try {
                marked += tenantScopedJobRunner.callForTenant(orgId, () -> markOrganization(now));
            } catch (Exception e) {
                // One organization's pass must not cost every other organization theirs.
                failed++;
                log.error("Auto-absent sweep could not mark organization {}: {}", orgId, e.getMessage(), e);
            }
        }
        log.info("Auto-absent sweep at {} looked at {} organization(s): {} absence(s) marked, {} failed",
                now, organizations.size(), marked, failed);
        return marked;
    }

    private int markOrganization(LocalDateTime now) {
        List<DueAbsence> due = dayMarker.findDueAbsences(now);
        int batchSize = Math.max(1, properties.getBatchSize());
        int marked = 0;
        for (int from = 0; from < due.size(); from += batchSize) {
            List<DueAbsence> batch = due.subList(from, Math.min(from + batchSize, due.size()));
            marked += transactions.execute("AutoAbsentSweep.markAbsent", () -> dayMarker.markAbsent(batch, now));
        }
        return marked;
    }
}
