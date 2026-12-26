package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Fields of an element type that may change after creation. Omitted fields are left as they are; "
        + "the code never changes.")
public record UpdateElementTypeRequest(
        @Schema(description = "Display name.")
        @Size(max = 200) String name,
        @Schema(description = "Group heading in pickers.")
        @Size(max = 50) String groupCode,
        @Schema(description = "Free-text description.")
        String description,
        @Schema(description = "Display position; lower comes first.")
        Integer sortOrder,
        @Schema(description = "False retires the type from pickers without touching the elements that carry it.")
        Boolean active
) {}
