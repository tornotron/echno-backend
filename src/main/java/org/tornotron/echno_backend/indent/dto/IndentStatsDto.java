package org.tornotron.echno_backend.indent.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Indent counts over the same access filter as the indent listing (#1130).
 */
@Schema(description = "Counts of indents.")
public record IndentStatsDto(
        @Schema(description = "Every indent the caller can see that matches the filters, cancelled ones included.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Pending, ordered or delayed: still waiting for the material to reach the site.")
        long open,
        @Schema(description = "Open, with an expected date before today in the sites' zone.")
        long overdue) {
}
