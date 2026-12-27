package org.tornotron.echno_backend.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema(description = "A single user's partial update within a batch: the user id and the fields to "
        + "change on them.")
public record UserPatchDto(
        @Schema(description = "Id of the user to update.", example = "31")
        Long id,

        @Schema(description = "Field names to new values.", implementation = UserUpdateFieldsDto.class)
        Map<String, Object> updates
) {
}
