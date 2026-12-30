package org.tornotron.echno_backend.task.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Task counts over the same search and access filter as the task listing (#1130).
 */
@Schema(description = "Counts of tasks.")
public record TaskStatsDto(
        @Schema(description = "Every task the caller can see that matches the filters.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Upcoming or ongoing.")
        long active,
        @Schema(description = "Not completed, progress is missing or below 100 percent, and an end date before today in "
                + "the sites' zone.")
        long overdue,
        @Schema(description = "Status completed, or progress at 100% or more.")
        long completed) {
}
