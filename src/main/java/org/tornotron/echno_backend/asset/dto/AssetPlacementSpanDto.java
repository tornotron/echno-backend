package org.tornotron.echno_backend.asset.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "One stretch of time an asset spent in one place, worked out from "
        + "consecutive entries in its movement ledger. This is what answers \"14 days at Central "
        + "Yard, 45 days at Silver Oak\".")
public record AssetPlacementSpanDto(
        @Schema(description = "Id of the ledger entry that started this placement.", example = "412")
        Long movementId,

        @Schema(description = "Id of the project the asset was on, null if it was on none.", example = "5", nullable = true)
        Long projectId,

        @Schema(description = "Name of the project the asset was on, as it read at the time.",
                example = "Silver Oak Residences")
        String projectName,

        @Schema(description = "Id of the storage location the asset sat at.", example = "9")
        Long locationId,

        @Schema(description = "Name of the storage location the asset sat at, as it read at the time.",
                example = "Silver Oak Site Store")
        String locationName,

        @Schema(description = "Id of the custodian who held the asset over this stretch.", example = "21")
        Long assignedToId,

        @Schema(description = "Name of the custodian who held the asset over this stretch.",
                example = "Suresh Nair")
        String assignedTo,

        @Schema(description = "When the asset arrived.", example = "2026-06-20T09:00:00")
        LocalDateTime from,

        @Schema(description = "When it left. Null on the placement it is still in.",
                example = "2026-08-04T16:30:00", nullable = true)
        LocalDateTime to,

        @Schema(description = "How many whole days the placement lasted, counted to now on the "
                + "placement the asset is still in.", example = "45")
        long days,

        @Schema(description = "Whether this is the placement the asset is in now.", example = "false")
        boolean current,

        @Schema(description = "The document the asset arrived here on, for example a site transfer "
                + "number. Null when the move was recorded on the asset itself.",
                example = "TRF-2026-000014", nullable = true)
        String referenceNumber,

        @Schema(description = "Id of the site transfer the asset arrived here on. Null when it did not "
                + "arrive on a transfer.", example = "31", nullable = true)
        Long siteTransferId,

        @Schema(description = "Why the asset arrived here.",
                example = "Mobilised to the Marina Heights site for the piling phase")
        String reason
) {
}
