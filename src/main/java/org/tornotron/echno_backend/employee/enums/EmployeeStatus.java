package org.tornotron.echno_backend.employee.enums;

public enum EmployeeStatus {
    active,
    inactive,
    /**
     * An employment status HR sets by hand for an extended absence, such as a sabbatical or long
     * medical leave. Approving a leave request does not set it. Whether someone is on leave on a
     * given date is read from the leave calendar ({@code leave_calendar}), which approval writes
     * and cancellation clears.
     */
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
