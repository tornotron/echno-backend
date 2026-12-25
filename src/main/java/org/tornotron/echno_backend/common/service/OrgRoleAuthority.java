package org.tornotron.echno_backend.common.service;

/**
 * The org-scoped role authority, written down once.
 *
 * <p>{@code JwtAuthConverter} mints {@code ORG_{orgId}_ROLE_{role}} from the old role rows, and
 * {@link OrganizationSecurityService} compares against that string. It goes with the old role code.
 */
public final class OrgRoleAuthority {

    private OrgRoleAuthority() {
    }

    /** The authority a caller carries when they hold {@code role} in {@code organizationId}. */
    public static String of(Long organizationId, String role) {
        return "ORG_" + organizationId + "_ROLE_" + role;
    }
}
