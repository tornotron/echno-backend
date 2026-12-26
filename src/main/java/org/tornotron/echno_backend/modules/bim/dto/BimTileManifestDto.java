package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

@Schema(description = "Short-lived presigned GET URLs for a version's glTF tiles, one per storey plus the coarse whole model.")
public record BimTileManifestDto(
        @Schema(description = "Id of the BIM model.")
        UUID modelId,
        @Schema(description = "Model version.")
        UUID versionId,
        @Schema(description = "Lifetime of the links in seconds.")
        long expiresInSeconds,
        @Schema(description = "Decimated whole model for the first paint.") String coarseUrl,
        @Schema(description = "Products with no storey, or null.") String unassignedUrl,
        @Schema(description = "One tile per storey.")
        List<StoreyTile> storeys
) {
    @Schema(description = "The 3D tile of one storey and the link to load it.")
    public record StoreyTile(@Schema(description = "IFC GlobalId of the storey.") String globalId, @Schema(description = "Storey name.") String name, @Schema(description = "Storey elevation, in model units.") Double elevation, @Schema(description = "Elements in the tile.") Integer elementCount, @Schema(description = "Presigned download link for the tile.") String url) {}
}
