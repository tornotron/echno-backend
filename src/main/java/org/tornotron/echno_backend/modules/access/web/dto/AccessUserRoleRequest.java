package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * One role a person should hold.
 *
 * @param roleId    the role
 * @param projectId the project it holds on, or null for across the organization; a role that
 *                  stands in for an old role takes no project yet
 */
@Schema(description = "A role to give a user.")
public record AccessUserRoleRequest(@Schema(description = "Id of the role.") @NotNull UUID roleId, @Schema(description = "Project the role holds on; null for the whole organisation.") Long projectId) {
}
