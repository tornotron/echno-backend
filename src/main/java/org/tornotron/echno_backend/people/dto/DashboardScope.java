package org.tornotron.echno_backend.people.dto;

/** What the caller's figures cover. */
public enum DashboardScope {
    /** Every employee of the organization. */
    ORGANIZATION,
    /** Only the employees on, and the attendance recorded at, the projects the caller is on. */
    ASSIGNED_PROJECTS,
    /** Nothing: the caller holds no people-dashboard grant and sees only their own approvals. */
    NONE
}
