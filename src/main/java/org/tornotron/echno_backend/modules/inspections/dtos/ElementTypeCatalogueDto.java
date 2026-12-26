package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One element type of the product-shipped catalogue. Read only.")
public record ElementTypeCatalogueDto(
        @Schema(description = "Stable slug.", example = "column") String code,
        @Schema(description = "Display name.")
        String name,
        @Schema(description = "Group: structure, openings, finishes, services, fire or general.", example = "structure") String groupCode,
        @Schema(description = "Free-text description.", nullable = true) String description,
        @Schema(description = "Display position; lower comes first.")
        int sortOrder,
        @Schema(description = "Whether the type is offered in pickers.")
        boolean active
) {}
