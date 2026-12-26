package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "A BIM model of a project with its versions, newest first.")
public record BimModelDto(
        @Schema(description = "Model id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Model name.")
        String name,
        @Schema(description = "Free-text description.")
        String description,
        @Schema(description = "The latest READY version, which the viewer opens by default.") UUID currentVersionId,
        @Schema(description = "Uploaded versions, newest first.")
        List<BimModelVersionDto> versions,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt
) {}
