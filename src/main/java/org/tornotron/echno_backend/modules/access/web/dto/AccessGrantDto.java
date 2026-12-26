package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One permission with the records it covers.
 *
 * @param permission {@code <area>:<action>}, for example {@code finance:read}
 * @param scope      {@code ALL}, {@code ASSIGNED_PROJECTS}, {@code RELATED} or {@code OWN}
 */
@Schema(description = "One permission of a role and the records it covers.")
public record AccessGrantDto(@Schema(description = "<area>:<action>.") String permission, @Schema(description = "ALL, ASSIGNED_PROJECTS, RELATED or OWN.") String scope) {
}
