package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One permission granted to a person directly, on top of their roles.
 *
 * @param permission {@code <area>:<action>}
 * @param scope      {@code ALL}, {@code ASSIGNED_PROJECTS}, {@code RELATED} or {@code OWN}
 * @param projectId  the project it holds on; null when it holds across the organization
 */
@Schema(description = "A permission a user holds, its scope and, if limited to one, its project.")
public record AccessUserGrantDto(@Schema(description = "<area>:<action>.") String permission, @Schema(description = "ALL, ASSIGNED_PROJECTS, RELATED or OWN.") String scope, @Schema(description = "Project it is limited to, or null.") Long projectId) {
}
