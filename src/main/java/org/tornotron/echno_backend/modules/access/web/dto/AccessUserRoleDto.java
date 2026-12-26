package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * One role a person holds, on one project or across the organization.
 *
 * @param roleId    the role
 * @param projectId the project it holds on; null when it holds across the organization
 */
@Schema(description = "A role a user holds.")
public record AccessUserRoleDto(@Schema(description = "Id of the role.") UUID roleId, @Schema(description = "Project the role holds on, or null for the whole organisation.") Long projectId) {
}
