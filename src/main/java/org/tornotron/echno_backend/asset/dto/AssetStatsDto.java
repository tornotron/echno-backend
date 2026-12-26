package org.tornotron.echno_backend.asset.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Headline figures for the assets a caller can see, counted in the database over the same access
 * filter as the register (#1130).
 */
@Schema(description = "Headline figures for the assets the caller can see.")
public record AssetStatsDto(
        @Schema(description = "Every asset the caller can see.")
        long total,
        @Schema(description = "Count per status as recorded on the asset. Only statuses in use are present; assets "
                + "with none are counted under an empty key.")
        Map<String, Long> byStatus,
        @Schema(description = "Days ahead the expiring documents figure looks.")
        int withinDays,
        @Schema(description = "Documents on those assets expiring from today to withinDays ahead, both inclusive.")
        long documentsExpiring,
        @Schema(description = "Documents on those assets that expired before today.")
        long documentsExpired) {
}
