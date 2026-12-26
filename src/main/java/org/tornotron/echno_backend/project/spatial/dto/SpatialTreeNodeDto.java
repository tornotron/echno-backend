package org.tornotron.echno_backend.project.spatial.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.project.spatial.SpatialLevel;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "A node of the site structure with its children nested.")
public record SpatialTreeNodeDto(
        @Schema(description = "Node id.")
        UUID id,
        @Schema(description = "Parent node, or null for a building.")
        UUID parentId,
        @Schema(description = "BUILDING, FLOOR, ZONE or ELEMENT.")
        SpatialLevel level,
        @Schema(description = "Short label, unique among siblings.")
        String code,
        @Schema(description = "Display name.")
        String name,
        @Schema(description = "Display position; lower comes first.")
        int sortOrder,
        @Schema(description = "Floors only; negative for basements.")
        Integer levelIndex,
        @Schema(description = "Element type slug, for elements.")
        String elementType,
        @Schema(description = "IFC GlobalId, or null.")
        String bimElementGuid,
        @Schema(description = "Drawing or grid reference, or null.")
        String externalRef,
        @Schema(description = "UTC instant archived, or null.")
        Instant archivedAt,
        List<SpatialTreeNodeDto> children
) {}
