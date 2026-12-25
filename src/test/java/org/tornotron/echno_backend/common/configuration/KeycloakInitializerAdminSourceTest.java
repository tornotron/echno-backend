package org.tornotron.echno_backend.common.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.GroupResource;
import org.keycloak.admin.client.resource.GroupsResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Who the forced TOTP enrolment treats as a System Admin: the holders of the role in the role
 * assignments, however they were given it, and a '/system-admin' subgroup member only where that
 * account's token groups still decide access. A failed read of the assignments falls back to the
 * subgroups instead of enrolling nobody.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class KeycloakInitializerAdminSourceTest {

    private static final String REALM = "echno-realm";
    private static final long ORGANIZATION = 5L;

    @Mock private Keycloak adminClient;
    @Mock private RealmResource realm;
    @Mock private UsersResource users;
    @Mock private GroupsResource groups;
    @Mock private KeycloakAdminAccounts adminAccounts;

    private final Map<String, UserResource> accounts = new HashMap<>();
    private final List<String> subgroupMembers = new ArrayList<>();
    private KeycloakInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new KeycloakInitializer(mock(Keycloak.class),
                mock(KeycloakInitializerConfigurationProperties.class), new ObjectMapper(),
                mock(KeycloakConfig.class), mock(DevFixtureProvisioner.class), adminAccounts);
        ReflectionTestUtils.setField(initializer, "admin", adminClient);
        ReflectionTestUtils.setField(KeycloakInitializer.class, "REALM_ID", REALM);
        initializer.adminLookupRetryDelay = Duration.ZERO;
        when(adminClient.realm(REALM)).thenReturn(realm);
        when(realm.users()).thenReturn(users);
        when(realm.groups()).thenReturn(groups);
        when(users.get(any())).thenAnswer(call -> accounts.computeIfAbsent(call.getArgument(0), this::account));
        anOrganizationWithASystemAdminSubgroup();
    }

    /** What the reads answer, with the role import finished. */
    private void read(Set<String> fromAssignments, Map<Long, Set<String>> groupOnly) {
        when(adminAccounts.systemAdmins())
                .thenReturn(new KeycloakAdminAccounts.SystemAdmins(fromAssignments, groupOnly, true));
    }

    @Test
    void aSystemAdminFromTheAssignmentsIsEnrolledWithNoSubgroup() {
        read(Set.of("granted-on-the-matrix"), Map.of());

        initializer.forceTotpEnrolmentForAdmins();

        assertThat(requiredActionsGivenTo("granted-on-the-matrix")).containsExactly("CONFIGURE_TOTP");
    }

    @Test
    void anExemptSystemAdminIsLeftAsToday() {
        read(Set.of("scripted-smoke"), Map.of());
        holdsRealmRoles(accounts.computeIfAbsent("scripted-smoke", this::account), "user", "mfa-exempt");

        initializer.forceTotpEnrolmentForAdmins();

        verify(accounts.get("scripted-smoke"), never()).update(any());
        verify(accounts.get("scripted-smoke"), never()).credentials();
    }

    @Test
    void aSubgroupMemberTheAssignmentsDoNotNameIsNotTouched() {
        subgroupMembers.add("removed-on-the-matrix");
        read(Set.of(), Map.of());

        initializer.forceTotpEnrolmentForAdmins();

        verify(users, never()).get("removed-on-the-matrix");
    }

    @Test
    void aSubgroupMemberWhoseTokenGroupsStillCountIsEnrolled() {
        subgroupMembers.addAll(List.of("bootstrap-admin", "removed-on-the-matrix"));
        read(Set.of(), Map.of(ORGANIZATION, Set.of("bootstrap-admin")));

        initializer.forceTotpEnrolmentForAdmins();

        assertThat(requiredActionsGivenTo("bootstrap-admin")).containsExactly("CONFIGURE_TOTP");
        verify(users, never()).get("removed-on-the-matrix");
    }

    @Test
    void everySubgroupMemberIsEnrolledWhileTheRoleImportHasNotFinished() {
        // Until then every account's token groups still decide access, so each member is an admin.
        subgroupMembers.add("in-the-subgroup");
        when(adminAccounts.systemAdmins()).thenReturn(
                new KeycloakAdminAccounts.SystemAdmins(Set.of("granted-on-the-matrix"), Map.of(), false));

        initializer.forceTotpEnrolmentForAdmins();

        assertThat(requiredActionsGivenTo("in-the-subgroup")).containsExactly("CONFIGURE_TOTP");
        assertThat(requiredActionsGivenTo("granted-on-the-matrix")).containsExactly("CONFIGURE_TOTP");
    }

    @Test
    void aFailedReadIsRetriedThenFallsBackToTheSubgroups() {
        subgroupMembers.add("in-the-subgroup");
        when(adminAccounts.systemAdmins())
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        initializer.forceTotpEnrolmentForAdmins();

        verify(adminAccounts, times(initializer.adminLookupAttempts)).systemAdmins();
        assertThat(requiredActionsGivenTo("in-the-subgroup")).containsExactly("CONFIGURE_TOTP");
    }

    @Test
    void aReadThatSucceedsOnRetryUsesTheAssignments() {
        subgroupMembers.add("in-the-subgroup");
        when(adminAccounts.systemAdmins())
                .thenThrow(new DataAccessResourceFailureException("database starting"))
                .thenReturn(new KeycloakAdminAccounts.SystemAdmins(
                        new LinkedHashSet<>(List.of("granted-by-invitation")), Map.of(), true));

        initializer.forceTotpEnrolmentForAdmins();

        assertThat(requiredActionsGivenTo("granted-by-invitation")).containsExactly("CONFIGURE_TOTP");
        verify(users, never()).get("in-the-subgroup");
    }

    @Test
    void theRoleImportIsReadUnderItsOwnName() {
        assertThat(KeycloakAdminAccounts.ROLE_IMPORT)
                .isEqualTo(org.tornotron.echno_backend.common.identity.keycloak.KeycloakRoleImport.NAME);
    }

    @Test
    void theOrganizationOfASubgroupPath() {
        assertThat(KeycloakInitializer.organizationOf("/org-5/system-admin")).isEqualTo(5L);
        assertThat(KeycloakInitializer.organizationOf("/org-12")).isEqualTo(12L);
        assertThat(KeycloakInitializer.organizationOf("/observers/system-admin")).isNull();
        assertThat(KeycloakInitializer.organizationOf(null)).isNull();
    }

    private void anOrganizationWithASystemAdminSubgroup() {
        GroupRepresentation organization = group("g-org", "/org-" + ORGANIZATION);
        GroupRepresentation systemAdmin = group("g-admin", "/org-" + ORGANIZATION + "/system-admin");
        GroupResource organizationGroup = mock(GroupResource.class);
        GroupResource systemAdminGroup = mock(GroupResource.class);
        when(groups.groups()).thenReturn(List.of(organization));
        when(groups.group("g-org")).thenReturn(organizationGroup);
        when(groups.group("g-admin")).thenReturn(systemAdminGroup);
        when(organizationGroup.getSubGroups(anyInt(), anyInt(), anyBoolean())).thenReturn(List.of(systemAdmin));
        when(systemAdminGroup.getSubGroups(anyInt(), anyInt(), anyBoolean())).thenReturn(List.of());
        when(systemAdminGroup.members()).thenAnswer(call -> subgroupMembers.stream().map(id -> {
            UserRepresentation member = new UserRepresentation();
            member.setId(id);
            return member;
        }).toList());
    }

    private static GroupRepresentation group(String id, String path) {
        GroupRepresentation group = new GroupRepresentation();
        group.setId(id);
        group.setPath(path);
        return group;
    }

    /** An account with a password and no OTP, holding only the default realm role. */
    private UserResource account(String id) {
        UserResource account = mock(UserResource.class);
        holdsRealmRoles(account, "user");
        CredentialRepresentation password = new CredentialRepresentation();
        password.setType("password");
        when(account.credentials()).thenReturn(List.of(password));
        when(account.toRepresentation()).thenReturn(new UserRepresentation());
        return account;
    }

    private static void holdsRealmRoles(UserResource account, String... names) {
        RoleMappingResource mappings = mock(RoleMappingResource.class);
        RoleScopeResource realmRoles = mock(RoleScopeResource.class);
        when(account.roles()).thenReturn(mappings);
        when(mappings.realmLevel()).thenReturn(realmRoles);
        List<RoleRepresentation> roles = new ArrayList<>();
        for (String name : names) {
            RoleRepresentation role = new RoleRepresentation();
            role.setName(name);
            roles.add(role);
        }
        when(realmRoles.listEffective()).thenReturn(roles);
    }

    private List<String> requiredActionsGivenTo(String id) {
        ArgumentCaptor<UserRepresentation> updated = ArgumentCaptor.forClass(UserRepresentation.class);
        verify(accounts.get(id)).update(updated.capture());
        return updated.getValue().getRequiredActions();
    }
}
