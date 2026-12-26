package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One person holding a role, on one project or across the organization.
 *
 * @param employeeId the person's membership in the organization
 * @param projectId  the project the role holds on; null when it holds across the organization
 */
@Schema(description = "A role assigned to a user.")
public record AccessAssignmentDto(@Schema(description = "Employee holding the role.") Long employeeId, @Schema(description = "Project it applies to, or null for the whole organisation.") Long projectId) {
}
