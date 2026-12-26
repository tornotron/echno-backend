package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * One permission to grant, with the records it covers.
 *
 * @param permission {@code <area>:<action>} from the catalog, for example {@code finance:edit}
 * @param scope      {@code ALL}, {@code ASSIGNED_PROJECTS}, {@code RELATED} or {@code OWN}; anything
 *                   but {@code ALL} only on an area the catalog marks scope aware
 */
@Schema(description = "A permission to give a role, with the scope it covers.")
public record AccessGrantRequest(@Schema(description = "<area>:<action> from the permission catalog, for example finance:edit.") @NotBlank String permission, @Schema(description = "ALL, ASSIGNED_PROJECTS, RELATED or OWN.") @NotBlank String scope) {
}
