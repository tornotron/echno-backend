package org.tornotron.echno_backend.people.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * The People dashboard for one date. Every section is always present; one the caller may not see
 * reads {@code {"access":"DENIED"}}.
 */
@Schema(description = "The People dashboard for one date. A section the caller may not see carries only access: DENIED.")
public record PeopleDashboardDto(
        @Schema(description = "The date the figures are for.", example = "2026-12-23")
        LocalDate date,
        @Schema(description = "Whether the date is a working day in the organization's calendar. On a weekly off or "
                + "holiday the attendance percentage is null.", example = "true")
        boolean workingDay,
        @Schema(description = "What the caller's figures cover: ORGANIZATION, ASSIGNED_PROJECTS (a project manager: "
                + "on site and attendance for their projects only) or NONE.", example = "ORGANIZATION")
        DashboardScope scope,
        @Schema(description = "Headcount and who is on leave. Organization-wide grant only.")
        HeadcountSection headcount,
        @Schema(description = "Who is on site.")
        OnSiteSection onSite,
        @Schema(description = "Attendance percentage, comparison with last week and the five-working-day trend.")
        AttendanceSection attendance,
        @Schema(description = "Leave requests waiting for the caller's decision. Every caller sees their own.")
        PendingApprovalsSection pendingLeaveApprovals) {
}
