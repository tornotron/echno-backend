package org.tornotron.echno_backend.attendance.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * An employee who, on what the auto-absent sweep read first, should be marked absent for a day. Read in
 * one transaction and marked in another, so it holds plain values and is checked again before the
 * row is written.
 *
 * @param employeeId   The employee.
 * @param employeeName The employee's name, copied onto the attendance row.
 * @param date         The day.
 * @param projects     Every open project they are assigned to; the row goes on their home project.
 */
public record DueAbsence(Long employeeId, String employeeName, LocalDate date, List<OnProject> projects) {

    public DueAbsence {
        projects = List.copyOf(projects);
    }

    /**
     * What marking the absence on one of the employee's projects would mean.
     *
     * @param projectId   The project.
     * @param projectName The project's name, copied onto the attendance row.
     * @param shiftId     The shift the cut-off was worked out from.
     * @param cutoff      When the absence falls due, or null when the project's settings do not mark
     *                    absences automatically or no shift says when the day starts.
     */
    public record OnProject(Long projectId, String projectName, Long shiftId, LocalDateTime cutoff) {

        boolean isDue(LocalDateTime now) {
            return cutoff != null && !now.isBefore(cutoff);
        }
    }
}
