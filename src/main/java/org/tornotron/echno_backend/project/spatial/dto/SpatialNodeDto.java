package org.tornotron.echno_backend.project.spatial.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.project.spatial.SpatialLevel;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "A node of a project's site structure with the path from its building down to it.")
public record SpatialNodeDto(
        @Schema(description = "Node id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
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
        @Schema(description = "Depth in the tree.")
        int depth,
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
        @Schema(description = "Ordered ancestors from the building down to and including this node.")
        List<SpatialPathSegment> spatialPath
) {}
