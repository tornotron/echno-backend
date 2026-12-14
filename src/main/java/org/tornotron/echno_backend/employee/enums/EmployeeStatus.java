package org.tornotron.echno_backend.employee.enums;

public enum EmployeeStatus {
    active,
    inactive,
    onLeave,
    terminated,
    resigned,
    probation,
    suspended;

    /**
     * Whether someone in this status still acts for the organization: signs in, holds their roles and is
     * told about its work. Null, a record never given a status, does not.
     */
    public static boolean actsForTheOrganization(EmployeeStatus status) {
        return status == active || status == onLeave || status == probation;
    }
}
