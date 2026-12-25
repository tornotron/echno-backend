package org.tornotron.echno_backend.common.configuration;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.ConditionalOnKeycloak;
import org.tornotron.echno_backend.common.identity.IdentityTokenMapper;
import org.tornotron.echno_backend.common.startup.StartupTaskState;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;

/**
 * The Keycloak accounts of the System Admins, for the forced second-factor enrolment. Admin-ness comes
 * from the role assignments, the same place every other check reads it, so a System Admin given the
 * role on the Roles and Permissions screen or by an accepted invitation counts exactly like one given it
 * any older way.
 *
 * <p>Both reads are plain statements with no tenant, since the enrolment runs at startup across every
 * organization. A failure is thrown, never answered as nobody: the caller decides what to do without
 * the list.
 */
@Component
@ConditionalOnKeycloak
public class KeycloakAdminAccounts {

    /**
     * The name {@code KeycloakRoleImport} records itself under once it has finished. Spelled out, as this
     * package may not name the Keycloak adapter's classes; a test keeps the two the same.
     */
    static final String ROLE_IMPORT = "keycloak-role-import";

    /** Large enough that a few System Admins per organization stay one statement. */
    private static final int BATCH = 500;

    /**
     * Everything the enrolment needs to know who the System Admins are, read together so one failure
     * stands for all of it.
     *
     * @param fromAssignments    the accounts of every holder of System Admin in the role assignments
     * @param groupOnlyMembers   the accounts whose token groups still decide access, by organization
     * @param roleImportFinished false while every account's token groups still decide access, which is
     *                           until the role import has finished once
     */
    public record SystemAdmins(Set<String> fromAssignments, Map<Long, Set<String>> groupOnlyMembers,
                               boolean roleImportFinished) {
    }

    private final AccessRoleHolders holders;
    private final JdbcTemplate jdbc;
    private final IdentityTokenMapper identities;
    private final StartupTaskState state;

    public KeycloakAdminAccounts(AccessRoleHolders holders, JdbcTemplate jdbc, IdentityTokenMapper identities,
                                 StartupTaskState state) {
        this.holders = holders;
        this.jdbc = jdbc;
        this.identities = identities;
        this.state = state;
    }

    /** The three reads below, together. Throws if any of them fails. */
    public SystemAdmins systemAdmins() {
        boolean importFinished = state.hasCompleted(ROLE_IMPORT);
        return new SystemAdmins(systemAdminSubjects(), groupOnlyMembers(), importFinished);
    }

    /** The Keycloak subjects of every user who holds System Admin across an organization, in any of them. */
    public Set<String> systemAdminSubjects() {
        List<Long> users = holders.usersAcrossEveryOrganization(AccessRoleHolders.SYSTEM_ADMIN);
        Set<String> subjects = new LinkedHashSet<>();
        for (int from = 0; from < users.size(); from += BATCH) {
            List<Long> batch = users.subList(from, Math.min(users.size(), from + BATCH));
            String placeholders = String.join(", ", Collections.nCopies(batch.size(), "?"));
            Object[] arguments = new Object[batch.size() + 1];
            arguments[0] = identities.issuer();
            for (int i = 0; i < batch.size(); i++) {
                arguments[i + 1] = batch.get(i);
            }
            subjects.addAll(jdbc.queryForList("SELECT subject FROM user_identity WHERE issuer = ? AND user_id IN ("
                    + placeholders + ") ORDER BY subject", String.class, arguments));
        }
        return subjects;
    }

    /**
     * The accounts whose token groups still decide access, by organization: those the first role import
     * found in an organization's group with no employee there (see {@code KeycloakTokenGroups}). Their
     * role in that organization comes from its subgroups, as no assignment can name them.
     */
    public Map<Long, Set<String>> groupOnlyMembers() {
        Map<Long, Set<String>> members = new HashMap<>();
        jdbc.query("SELECT subject, organization_id FROM keycloak_group_only_member", rows -> {
            members.computeIfAbsent(rows.getLong(2), organization -> new HashSet<>()).add(rows.getString(1));
        });
        return members;
    }
}
