package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.access.api.AccessRoleAssignments.AssignableRole;

import java.util.UUID;

/**
 * A role the caller may give in an invitation, read by the rule the invitation itself is checked by.
 *
 * @param id                   the role's id, as {@link InvitationRoleDto#roleId()} takes it
 * @param slug                 its stable machine name
 * @param name                 what a form shows
 * @param subtitle             a short qualifier under the name, or null
 * @param description          what the role is for, or null
 * @param organizationWideOnly the role holds across the organization only, so an invitation that names
 *                             a project for it is refused
 */
@Schema(description = "A role the caller may give in an invitation. Only roles the caller's own roles may "
        + "assign are listed, by the same rule that checks the invitation when it is sent.")
public record InvitationAssignableRoleDto(
        @Schema(description = "Role id, as an invitation's roleId takes it.", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "Stable identifier of the role. It never changes on rename.",
                example = "site-engineer", requiredMode = Schema.RequiredMode.REQUIRED)
        String slug,
        @Schema(description = "Display name.", example = "Site Engineer", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "Short qualifier under the name, or null.", nullable = true)
        String subtitle,
        @Schema(description = "What the role is for, or null.", nullable = true)
        String description,
        @Schema(description = "True if the role holds across the organization only: an invitation that names a "
                + "project for it is refused with 400.", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean organizationWideOnly) {

    public static InvitationAssignableRoleDto of(AssignableRole role) {
        return new InvitationAssignableRoleDto(role.id(), role.slug(), role.name(), role.subtitle(),
                role.description(), role.organizationWideOnly());
    }
}
