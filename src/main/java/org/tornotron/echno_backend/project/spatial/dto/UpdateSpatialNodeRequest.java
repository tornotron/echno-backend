package org.tornotron.echno_backend.project.spatial.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Partial update; every field is optional and an omitted field is left as it is.")
public record UpdateSpatialNodeRequest(
        @Schema(description = "Short label, unique among siblings.")
        @Size(max = 50) String code,
        @Schema(description = "Display name.")
        @Size(max = 200) String name,
        @Schema(description = "Display position; lower comes first.")
        Integer sortOrder,
        @Schema(description = "Floors only; negative for basements, 0 for ground.")
        Integer levelIndex,
        @Schema(description = "Element type slug; elements only.")
        @Size(max = 50) String elementType,
        @Schema(description = "IFC GlobalId, unique within the project.")
        @Size(max = 100) String bimElementGuid,
        @Schema(description = "Drawing or grid reference.")
        @Size(max = 200) String externalRef
) {}
