package org.tornotron.echno_backend.siteTransfer.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "An asset a site transfer can send: one that is at the sending project and "
        + "storage location, and not already in transit on another transfer.")
public record SiteTransferAssetOptionDto(
        @Schema(description = "Database id of the asset, sent as assetId on an ASSET line.", example = "12")
        Long id,

        @Schema(description = "The organization's own code for the asset.", example = "AST-0021", nullable = true)
        String assetCode,

        @Schema(description = "Name of the asset.", example = "JCB 3DX Backhoe Loader")
        String name,

        @Schema(description = "Asset type, a kebab-case value defined by the frontend.",
                example = "heavy-equipment", nullable = true)
        String type,

        @Schema(description = "Current lifecycle status, a kebab-case value defined by the frontend.",
                example = "in-use", nullable = true)
        String status,

        @Schema(description = "Name of the person the asset is assigned to.", example = "Ravi Kumar", nullable = true)
        String assignedTo
) {
}
