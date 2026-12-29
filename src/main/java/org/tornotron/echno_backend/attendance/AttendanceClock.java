package org.tornotron.echno_backend.attendance;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * The attendance module's idea of what day and time it is: the wall clock in the one zone shift
 * times are read in, {@code echno.attendance.zone}, which follows {@code echno.site.zone} unless it
 * is set itself. The JVM runs in UTC, so {@code LocalDate.now()} would give yesterday's date until
 * 05:30 in India.
 *
 * <p>Regularization by date, the auto-absent sweep and the People dashboard all read it, so they
 * cannot disagree about which day it is. No organization records a zone of its own yet, so every
 * organization's shifts are read in this one.
 */
@Component
public class AttendanceClock {

    private final Clock clock;

    @Autowired
    public AttendanceClock(@Value("${echno.attendance.zone:Asia/Kolkata}") String zone) {
        this(Clock.system(ZoneId.of(zone)));
    }

    /** A given clock, for a test that fixes the time. */
    public AttendanceClock(Clock clock) {
        this.clock = clock;
    }

    /** The clock itself, already in the attendance zone. */
    public Clock clock() {
        return clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
