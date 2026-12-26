package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.util.UUID;

@Schema(description = "One IfcProduct of a model, stable across versions by its IFC GlobalId.")
public record BimElementDto(
        @Schema(description = "Element id.")
        UUID id,
        @Schema(description = "Id of the BIM model.")
        UUID modelId,
        @Schema(description = "IFC GlobalId.")
        String globalId,
        @Schema(description = "IFC entity type, for example IfcWall.")
        String ifcType,
        @Schema(description = "Element name from the IFC.")
        String name,
        @Schema(description = "GlobalId of the containing storey, or null.")
        String storeyGlobalId,
        @Schema(description = "GlobalId of the containing space, or null.")
        String spaceGlobalId,
        @Schema(description = "Bounding box {min:[x,y,z], max:[x,y,z]} in model coordinates.")
        Map<String, Object> bbox,
        @Schema(description = "IFC property sets.")
        Map<String, Object> properties,
        @Schema(description = "The ELEMENT-level spatial node this product became, if any.") UUID spatialNodeId,
        @Schema(description = "First model version that had it.")
        UUID firstSeenVersionId,
        @Schema(description = "Latest model version that had it.")
        UUID lastSeenVersionId,
        @Schema(description = "True when absent from the latest version.")
        boolean retired,
        @Schema(description = "Element it was merged into, or null.")
        UUID mergedIntoId
) {}
