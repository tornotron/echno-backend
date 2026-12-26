package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * A role just created, with no grants yet.
 *
 * @param id   the new role's id
 * @param slug its stable machine name, made from its name
 */
@Schema(description = "The role that was just created.")
public record AccessRoleCreatedDto(@Schema(description = "Id of the new role.") UUID id, @Schema(description = "Slug of the new role.") String slug) {
}
