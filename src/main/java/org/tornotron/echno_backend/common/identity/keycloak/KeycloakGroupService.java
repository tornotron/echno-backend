package org.tornotron.echno_backend.common.identity.keycloak;

import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.identity.ConditionalOnKeycloak;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Manages Keycloak groups for organization membership and org-scoped roles.
 *
 * Group structure in Keycloak:
 *
 *   org-{id}/                  ← parent group (org membership)
 *     ├── system-admin         ← role subgroup
 *     ├── org-manager          ← role subgroup
 *     ├── hr-admin             ← role subgroup
 *     └── project-manager      ← role subgroup
 *
 * When a user is added to "org-5", their JWT gets group "/org-5" → authority ORG_MEMBER_5
 *
 * The parent group handles MEMBERSHIP (are you part of this org?). A person's role within the org lives in
 * Echno's role assignments, not here. The role subgroups remain for machine logins, which have no employee
 * record and are placed in one by an operator, and for the reads described at the role subgroup section.
 */
@Slf4j
@Service
@ConditionalOnKeycloak
public class KeycloakGroupService {

    /** Only a parent holding a same-named subgroup can add a result, and no such parent is expected. */
    private static final int EXACT_SEARCH_LIMIT = 100;
    private static final int MEMBER_PAGE = 200;

    @Value("${keycloak-initializer.url}")
    private String authServerUrl;

    @Value("${keycloak-initializer.application-realm}")
    private String realm;

    @Value("${keycloak.client-id}")
    private String clientId;

    @Value("${keycloak.secret}")
    private String clientSecret;

    // ==========================================
    // ORGANIZATION GROUP METHODS (existing)
    // ==========================================

    /**
     * Creates the top-level organization group in Keycloak and its default role subgroups.
     *
     * After this call the Keycloak group tree holds org-{organizationId} with one subgroup per
     * OrgRole value beneath it. The list is not repeated here: naming it is what let this comment
     * and the guide fall three roles behind the enum.
     *
     * @return the Keycloak group ID of the parent org group
     */
    public String createOrganizationGroup(String organizationId, String organizationName) {
        Keycloak keycloak = getKeycloakAdminClient();

        try {
            // Step 1: Create the parent organization group (e.g., "org-5")
            GroupRepresentation group = new GroupRepresentation();
            group.setName("org-" + organizationId);
            group.singleAttribute("organizationId", organizationId);
            group.singleAttribute("organizationName", organizationName);

            Response response = keycloak.realm(realm).groups().add(group);

            if (response.getStatus() != 201) {
                String error = response.readEntity(String.class);
                response.close();
                throw new RuntimeException(
                        "Failed to create organization group 'org-" + organizationId + "' in Keycloak (status "
                                + response.getStatus() + "): " + error);
            }

            String locationHeader = response.getHeaderString("Location");
            String groupId = locationHeader.substring(locationHeader.lastIndexOf('/') + 1);
            response.close();

            log.info("Created organization group 'org-{}' with Keycloak ID: {}", organizationId, groupId);

            // Step 2: Create default role subgroups under this org group
            createDefaultRoleSubgroups(keycloak, groupId, organizationId);

            return groupId;
        } finally {
            keycloak.close();
        }
    }

    public void addUserToOrganization(String userId, String organizationId) {
        Keycloak keycloak = getKeycloakAdminClient();

        try {
            String groupId = findOrgGroupId(keycloak, organizationId);
            if (groupId == null) {
                throw new RuntimeException(
                        "Cannot add user to organization: group 'org-" + organizationId + "' was not found in Keycloak");
            }
            keycloak.realm(realm).users().get(userId).joinGroup(groupId);
            log.info("Added user {} to organization group 'org-{}'", userId, organizationId);
        } finally {
            keycloak.close();
        }
    }

    /**
     * Removes a user from an organization: every role subgroup first, then the parent group.
     *
     * <p>The role subgroups have to go too, and that is the whole point of this method rather
     * than an incidental tidy-up. Keycloak records membership of {@code /org-5} and of
     * {@code /org-5/system-admin} as two independent rows, so leaving the parent leaves the
     * subgroup untouched. A user offboarded that way keeps the {@code ORG_5_ROLE_system-admin}
     * authority and loses only {@code ORG_MEMBER_5}, which is the one state the whole authority
     * model has no answer for: {@code TenantFilter} resolves a tenant from the membership
     * authority, so the leftover role decides nothing today, and it would decide everything the
     * moment anything started reading a role as entitlement on its own.
     *
     * <p>Roles are cleared before membership so that a failure part-way through leaves the
     * weaker state rather than the stronger one. Subgroups are found by path rather than from
     * {@link OrgRole}, so a subgroup created by hand in Keycloak is removed as well.
     */
    public void removeUserFromOrganization(String userId, String organizationId) {
        Keycloak keycloak = getKeycloakAdminClient();

        try {
            removeAllOrgRoleSubgroupMemberships(keycloak, userId, organizationId);

            String groupId = findOrgGroupId(keycloak, organizationId);
            if (groupId == null) {
                log.warn("Cannot remove user from organization: organization group 'org-{}' not found in Keycloak", organizationId);
                return;
            }
            keycloak.realm(realm).users().get(userId).leaveGroup(groupId);
            log.info("Removed user {} from organization group 'org-{}'", userId, organizationId);
        } finally {
            keycloak.close();
        }
    }

    /**
     * Takes the user out of every role subgroup beneath {@code org-{organizationId}}.
     *
     * <p>Reads the user's own group list and filters it by path, so it covers roles that are no
     * longer in {@link OrgRole} and subgroups an operator added by hand, neither of which a loop
     * over the enum would reach.
     */
    private void removeAllOrgRoleSubgroupMemberships(Keycloak keycloak, String userId, String organizationId) {
        String subgroupPathPrefix = "/org-" + organizationId + "/";

        List<GroupRepresentation> roleSubgroups = keycloak.realm(realm).users().get(userId).groups().stream()
                .filter(group -> group.getPath() != null && group.getPath().startsWith(subgroupPathPrefix))
                .toList();

        for (GroupRepresentation subgroup : roleSubgroups) {
            keycloak.realm(realm).users().get(userId).leaveGroup(subgroup.getId());
            log.info("Removed user {} from role subgroup '{}'", userId, subgroup.getPath());
        }
    }

    /**
     * Deletes the organization group and ALL its subgroups (role subgroups are deleted automatically
     * by Keycloak when the parent group is removed).
     */
    public void deleteOrganizationGroup(String organizationId) {
        Keycloak keycloak = getKeycloakAdminClient();

        try {
            String groupId = findOrgGroupId(keycloak, organizationId);
            if (groupId != null) {
                keycloak.realm(realm).groups().group(groupId).remove();
                log.info("Deleted organization group 'org-{}' and all role subgroups", organizationId);
            }
        } finally {
            keycloak.close();
        }
    }

    public List<String> getUserOrganizations(String userId) {
        Keycloak keycloak = getKeycloakAdminClient();

        try {
            List<GroupRepresentation> userGroups = keycloak.realm(realm)
                    .users().get(userId).groups();

            return userGroups.stream()
                    .filter(g -> g.getName().startsWith("org-"))
                    .map(g -> g.getName().substring(4)) // Remove "org-" prefix
                    .toList();
        } finally {
            keycloak.close();
        }
    }

    // ==========================================
    // ROLE SUBGROUP READS
    // ==========================================
    // Nothing writes a person into a role subgroup any more: a person's role is in Echno's role
    // assignments. The subgroups are still made with each organization and still read, because a machine
    // login is placed in one by an operator (observation-producer), the startup MFA reconcile reads the
    // '/system-admin' members whose token groups still count, and the one-time role import reads them all.

    /**
     * Who is in each of an organization's role subgroups, by Keycloak id, for the role import. Empty
     * when the organization has no group, which is not a failure: nobody can hold a role in it.
     * A subgroup that does not match a role in {@link OrgRole} is left out.
     */
    public Map<OrgRole, List<String>> roleSubgroupMembers(String organizationId) {
        Keycloak keycloak = getKeycloakAdminClient();
        try {
            String orgGroupId = findOrgGroupId(keycloak, organizationId);
            if (orgGroupId == null) {
                return Map.of();
            }
            Map<OrgRole, List<String>> members = new EnumMap<>(OrgRole.class);
            for (OrgRole role : OrgRole.values()) {
                String subgroupId = findRoleSubgroupId(keycloak, orgGroupId, role.getGroupName());
                if (subgroupId != null) {
                    members.put(role, allMembers(keycloak, subgroupId));
                }
            }
            return members;
        } finally {
            keycloak.close();
        }
    }

    /**
     * Who is in an organization's own group, by Keycloak id. Empty when the organization has no group.
     */
    public List<String> organizationGroupMembers(String organizationId) {
        Keycloak keycloak = getKeycloakAdminClient();
        try {
            String orgGroupId = findOrgGroupId(keycloak, organizationId);
            return orgGroupId == null ? List.of() : allMembers(keycloak, orgGroupId);
        } finally {
            keycloak.close();
        }
    }

    private List<String> allMembers(Keycloak keycloak, String groupId) {
        List<String> ids = new ArrayList<>();
        for (int first = 0; ; first += MEMBER_PAGE) {
            List<UserRepresentation> page = keycloak.realm(realm).groups().group(groupId).members(first, MEMBER_PAGE);
            page.forEach(user -> ids.add(user.getId()));
            if (page.size() < MEMBER_PAGE) {
                return ids;
            }
        }
    }

    // ==========================================
    // PRIVATE HELPERS
    // ==========================================

    /**
     * Creates default role subgroups under an organization group.
     * Called automatically when a new organization is created.
     *
     * Every OrgRole enum value becomes a subgroup, so the list is whatever the enum holds rather
     * than a set named here that would go stale the next time a role is added.
     */
    private void createDefaultRoleSubgroups(Keycloak keycloak, String orgGroupId, String organizationId) {
        for (OrgRole role : OrgRole.values()) {
            createRoleSubgroup(keycloak, orgGroupId, organizationId, role);
        }
    }

    private void createRoleSubgroup(Keycloak keycloak, String orgGroupId,
                                    String organizationId, OrgRole role) {
        GroupRepresentation subgroup = new GroupRepresentation();
        subgroup.setName(role.getGroupName());

        Response response = keycloak.realm(realm).groups().group(orgGroupId).subGroup(subgroup);

        if (response.getStatus() != 201) {
            String error = response.readEntity(String.class);
            response.close();
            throw new RuntimeException(
                    "Failed to create role subgroup '" + role.getGroupName() + "' under 'org-" + organizationId
                            + "' in Keycloak (status " + response.getStatus() + "): " + error);
        }

        response.close();

        log.debug("Created role subgroup '{}' under org-{}", role.getGroupName(), organizationId);
    }

    /**
     * Finds the Keycloak group ID for an organization's parent group, by its exact name.
     *
     * <p>This is the tenant boundary for every group write below, so a near match must never pass.
     * Keycloak's default search matches any part of a name, so {@code org-5} also finds {@code org-50},
     * and with its own group missing the search returned the other organization's. The exact search can
     * still return a parent whose subgroup carries the name, so the result is checked by path as well.
     *
     * @return the group ID, or null if this organization has no group
     */
    String findOrgGroupId(Keycloak keycloak, String organizationId) {
        String name = "org-" + organizationId;
        String path = "/" + name;
        List<GroupRepresentation> groups = keycloak.realm(realm).groups().groups(name, true, 0, EXACT_SEARCH_LIMIT, true);

        Optional<String> groupId = groups.stream()
                .filter(group -> path.equals(group.getPath()))
                .map(GroupRepresentation::getId)
                .findFirst();
        if (groupId.isEmpty()) {
            log.warn("Organization group '{}' not found in Keycloak", name);
        }
        return groupId.orElse(null);
    }

    /**
     * Finds the Keycloak group ID for a role subgroup within an org group.
     *
     * This explicitly fetches the subgroups of the parent org group
     * and searches for a subgroup with the matching role name.
     *
     * @param orgGroupId the Keycloak ID of the parent org group
     * @param roleName   the subgroup name to find (e.g., "system-admin")
     * @return the subgroup ID, or null if not found
     */
    private String findRoleSubgroupId(Keycloak keycloak, String orgGroupId, String roleName) {
        // Explicitly fetch subgroups using getSubGroups() API with parameters
        // Parameters: first (offset), max (limit), briefRepresentation
        List<GroupRepresentation> subGroups = keycloak.realm(realm).groups()
                .group(orgGroupId).getSubGroups(0, Integer.MAX_VALUE, false);

        if (subGroups == null || subGroups.isEmpty()) {
            log.warn("No subgroups found for organization group ID: {}", orgGroupId);
            return null;
        }

        return subGroups.stream()
                .filter(sg -> sg.getName().equals(roleName))
                .findFirst()
                .map(GroupRepresentation::getId)
                .orElse(null);
    }

    String realm() {
        return realm;
    }

    /** An admin client for this realm as the backend's own service account. The caller closes it. */
    Keycloak adminClient() {
        return getKeycloakAdminClient();
    }

    private Keycloak getKeycloakAdminClient() {
        return KeycloakBuilder.builder()
                .serverUrl(authServerUrl)
                .realm(realm)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .grantType("client_credentials")
                .build();
    }
}
