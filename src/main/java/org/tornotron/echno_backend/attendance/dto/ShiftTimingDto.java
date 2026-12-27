package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Schema(description = "A named work shift with its timing windows and work-hour thresholds.")
@Builder
public record ShiftTimingDto(
        @Schema(description = "Id of the shift timing.", example = "5")
        Long id,

        @Schema(description = "Display name of the shift.", example = "General Shift")
        String shiftName,

        @Schema(description = "Scheduled start time.", example = "09:00:00")
        LocalTime startTime,

        @Schema(description = "Scheduled end time.", example = "18:00:00")
        LocalTime endTime,

        @Schema(description = "Start of the lunch break.", example = "13:00:00")
        LocalTime lunchBreakStart,

        @Schema(description = "End of the lunch break.", example = "13:30:00")
        LocalTime lunchBreakEnd,

        @Schema(description = "Minutes of grace allowed after startTime before an arrival counts as late.", example = "15")
        Integer gracePeriodMinutes,

        @Schema(description = "Minimum hours worked to be counted as a full day.", example = "8.0")
        BigDecimal minimumWorkHours,

        @Schema(description = "Hours worked below which the day is counted as a half day.", example = "4.0")
        BigDecimal halfDayWorkHours,

        @Schema(description = "Hours worked beyond which time is counted as overtime.", example = "9.0")
        BigDecimal overtimeThreshold,

        @Schema(description = "Timestamp the shift timing was created.", example = "2026-01-01T09:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp the shift timing was last updated.", example = "2026-02-05T10:00:00")
        LocalDateTime updatedAt
) {
}
