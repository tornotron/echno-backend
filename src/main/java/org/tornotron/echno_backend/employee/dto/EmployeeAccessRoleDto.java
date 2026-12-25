package org.tornotron.echno_backend.employee.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * One role the employee holds, as the Roles and Permissions screen names it.
 *
 * @param roleId      the role
 * @param name        its display name
 * @param projectId   the project it holds on; null when it holds across the organization
 * @param projectName that project's name; null when it holds across the organization
 */
@Schema(description = "A role the employee holds, made from a starting role or by the organization, across "
        + "the organization or on one project.")
public record EmployeeAccessRoleDto(
        @Schema(description = "Id of the role.", example = "6f1c2d3e-4a5b-4c6d-8e7f-901a2b3c4d5e")
        UUID roleId,
        @Schema(description = "Display name of the role.", example = "Project Manager")
        String name,
        @Schema(description = "Id of the project the role holds on; absent when it holds across the organization.",
                example = "12", nullable = true)
        Long projectId,
        @Schema(description = "Name of that project; absent when the role holds across the organization.",
                example = "Harbour View", nullable = true)
        String projectName) {
}
