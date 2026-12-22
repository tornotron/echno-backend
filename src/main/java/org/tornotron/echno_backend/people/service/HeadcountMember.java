package org.tornotron.echno_backend.people.service;

import org.tornotron.echno_backend.employee.enums.EmployeeStatus;

import java.time.LocalDateTime;

/**
 * One employee the People dashboard counts: in a headcount status, across the organization or on
 * the projects the caller reaches. Read by a JPQL constructor expression.
 *
 * @param employeeId  the employee's id
 * @param status      active, probation or onLeave
 * @param joiningDate when they joined, or null when nobody recorded it; someone who joins after a
 *                    date is not counted on it
 */
public record HeadcountMember(Long employeeId, EmployeeStatus status, LocalDateTime joiningDate) {
}
