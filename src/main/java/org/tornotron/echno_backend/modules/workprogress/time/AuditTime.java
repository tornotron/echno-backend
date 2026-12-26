package org.tornotron.echno_backend.modules.workprogress.time;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Audit timestamps in the module (a bill's submission, verification, certification and approval,
 * a payment's request, authorization and settlement, a payment authorizer's set and change times)
 * are UTC wall time, like {@code createdAt} and {@code updatedAt} beside them.
 *
 * <p>The module's clock carries the sites' zone so that "today" is a site date, and
 * {@code LocalDateTime.now(clock)} on it gives site wall time. These were written that way until
 * the work-progress-006 changeset moved them to UTC. Reading the instant off the clock keeps the
 * fixed clocks in tests working while making the zone explicit.
 */
public final class AuditTime {

    private AuditTime() {
    }

    /** The clock's current instant as UTC wall time, for an audit column. */
    public static LocalDateTime utcNow(Clock clock) {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
