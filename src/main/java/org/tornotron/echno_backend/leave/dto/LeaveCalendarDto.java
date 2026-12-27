package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.leave.enums.HalfDayType;

import java.time.LocalDate;

@Schema(description = "One day of leave for one employee, as shown on the leave calendar.")
public record LeaveCalendarDto(
        @Schema(description = "Id of the calendar entry.", example = "9021")
        Long id,

        @Schema(description = "Id of the organization the employee belongs to.", example = "2")
        Long organizationId,

        @Schema(description = "Id of the employee on leave.", example = "18")
        Long employeeId,

        @Schema(description = "Name of the employee on leave.", example = "Ravi Kumar")
        String employeeName,

        @Schema(nullable = true, description = "Department of the employee on leave. Copied from the employee "
                + "record when the entry is written, and null where that record carries no department.", example = "Civil")
        String department,

        @Schema(description = "Id of the leave request this entry comes from.", example = "241")
        Long leaveRequestId,

        @Schema(description = "The date this entry covers.", example = "2026-09-15")
        LocalDate leaveDate,

        @Schema(description = "Whether the day is a full day or a half day of leave.", example = "FULL_DAY")
        HalfDayType dayType,

        @Schema(description = "Short code of the leave type taken.", example = "CL")
        String leaveTypeCode,

        @Schema(description = "Display name of the leave type taken.", example = "Casual Leave")
        String leaveTypeName
) {
}
