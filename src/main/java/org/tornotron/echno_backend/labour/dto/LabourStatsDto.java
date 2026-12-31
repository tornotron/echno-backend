package org.tornotron.echno_backend.labour.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Labour counts over the same records as the labour listing (#1130).
 */
@Schema(description = "Counts of labour records.")
public record LabourStatsDto(
        @Schema(description = "Every labour record in the organization that matches the filters.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Count per employment type, keyed by the type name. Every type is present, zero when none match.")
        Map<String, Long> byEmploymentType,
        @Schema(description = "Status ACTIVE.")
        long active,
        @Schema(description = "Status ON_LEAVE.")
        long onLeave) {
}
