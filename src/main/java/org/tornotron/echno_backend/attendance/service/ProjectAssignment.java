package org.tornotron.echno_backend.attendance.service;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * One employee's assignment to one project, with what deciding their absence needs: their name for
 * the row, when they joined, and their own shift if they have one.
 *
 * @param projectId    The project.
 * @param projectName  The project's name, copied onto the attendance row.
 * @param employeeId   The employee.
 * @param employeeName The employee's name, copied onto the attendance row.
 * @param joiningDate  When they joined, or null when not recorded.
 * @param shiftId      Their own shift, or null when they have none.
 * @param shiftStart   Their own shift's start, or null when they have none.
 */
public record ProjectAssignment(Long projectId, String projectName, Long employeeId, String employeeName,
                                LocalDateTime joiningDate, Long shiftId, LocalTime shiftStart) {
}
