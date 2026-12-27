package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import org.tornotron.echno_backend.attendance.enums.RegularizationStatus;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A request to correct an attendance record that is missing one or more clock events.")
@Builder
public record AttendanceRegularizationDto(
        @Schema(description = "Id of the regularization request.", example = "56")
        Long id,

        @Schema(description = "Id of the attendance record being corrected.", example = "781")
        Long attendanceId,

        @Schema(description = "Reason given for the missing events.", example = "Phone battery died before evening clock-out")
        String reason,

        @Schema(description = "Name or id of the person who submitted the request.", example = "Ravi Kumar")
        String requestedBy,

        @Schema(description = "Id of the employee who submitted the request, stored alongside the name so "
                + "regularizations can be filtered by requester.", example = "18")
        Long requestedById,

        @Schema(description = "Timestamp the request was submitted.", example = "2026-01-16T08:30:00")
        LocalDateTime requestedAt,

        @Schema(description = "Name or id of the person who approved or rejected the request.", example = "Anand Rajashekar")
        String approvedBy,

        @Schema(description = "Id of the employee who approved or rejected the request, if known.", example = "5")
        Long approvedById,

        @Schema(description = "Timestamp the request was approved or rejected.", example = "2026-01-16T11:00:00")
        LocalDateTime approvedAt,

        @Schema(description = "Current status of the request.", example = "PENDING")
        RegularizationStatus status,

        @Schema(description = "Reason given when the request is rejected.", example = "No corroborating movement record for the claimed hours")
        String rejectionReason,

        @Schema(description = "Clock event types missing from the original attendance record.", example = "[\"EVENING_CLOCK_OUT\"]")
        List<String> missingEvents
) {
}
