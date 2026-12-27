package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema(description = "A single organization's partial update within a batch: the organization id "
        + "and the fields to change on it.")
public record OrganizationPatchDto(
        @Schema(description = "Id of the organization to update.", example = "2")
        Long id,

        @Schema(description = "Field names to new values.", implementation = OrganizationUpdateFieldsDto.class)
        Map<String, Object> updates
) {
}
