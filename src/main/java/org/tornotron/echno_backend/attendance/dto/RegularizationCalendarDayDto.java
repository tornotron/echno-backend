package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import org.tornotron.echno_backend.attendance.enums.RegularizationCalendarState;
import org.tornotron.echno_backend.attendance.enums.RegularizationStatus;

import java.time.LocalDate;

@Schema(description = "One day of an employee's regularization calendar: what the day's "
        + "attendance looks like and whether a regularization or a leave can be raised for it.")
@Builder
public record RegularizationCalendarDayDto(
        @Schema(description = "The day.", example = "2026-08-27")
        LocalDate date,

        @Schema(description = "What the calendar shows for the day.", example = "MISSING")
        RegularizationCalendarState state,

        @Schema(description = "Whether the employee can act on the day: raise a regularization or "
                + "apply for leave. True for missing and incomplete days, and for non-working days, "
                + "where the employee may have worked a weekly off.", example = "true")
        boolean actionable,

        @Schema(description = "The day's attendance record, when there is one. Where the employee "
                + "has records on more than one project, the one the state was read from.",
                example = "781", nullable = true)
        Long attendanceId,

        @Schema(description = "Project of that record.", example = "12", nullable = true)
        Long projectId,

        @Schema(description = "Name of that project.", example = "Lakeview Residency Block B", nullable = true)
        String projectName,

        @Schema(description = "The most recent regularization request for the day, when there is one.",
                example = "7", nullable = true)
        Long regularizationId,

        @Schema(description = "Status of that request.", example = "REJECTED", nullable = true)
        RegularizationStatus regularizationStatus,

        @Schema(description = "Reason given when that request was rejected.", nullable = true,
                example = "Clock-in time does not match the site register")
        String rejectionReason,

        @Schema(description = "Leave type on a leave day, when known.", example = "Casual Leave",
                nullable = true)
        String leaveType
) {
}
