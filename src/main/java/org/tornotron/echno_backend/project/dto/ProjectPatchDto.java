package org.tornotron.echno_backend.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema(description = "A single project's partial update within a batch: the project id and the map of "
        + "fields to change on it.")
public record ProjectPatchDto(
        @Schema(description = "Id of the project to update.", example = "42")
        Long id,

        @Schema(description = "Field names to new values.", implementation = ProjectUpdateFieldsDto.class)
        Map<String, Object> updates
) {
}
