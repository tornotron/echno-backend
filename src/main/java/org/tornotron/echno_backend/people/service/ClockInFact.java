package org.tornotron.echno_backend.people.service;

import java.time.LocalDate;

/**
 * One morning clock-in, as the People dashboard needs it. Read by a JPQL constructor expression.
 *
 * @param date           the attendance date
 * @param employeeId     who clocked in
 * @param projectId      the project the attendance row is on
 * @param withinGeofence whether the clock-in was inside the project's geofence; null where the
 *                       project has none, which counts as on site
 * @param clockedOut     whether the same attendance row also has an evening clock-out
 */
public record ClockInFact(LocalDate date, Long employeeId, Long projectId, Boolean withinGeofence, Boolean clockedOut) {

    /** Inside the geofence, or on a project with none. */
    public boolean onSite() {
        return !Boolean.FALSE.equals(withinGeofence);
    }
}
