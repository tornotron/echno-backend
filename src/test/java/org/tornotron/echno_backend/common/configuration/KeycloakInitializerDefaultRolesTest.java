package org.tornotron.echno_backend.common.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleResource;
import org.keycloak.admin.client.resource.RolesResource;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The default-role reconcile (#1149): every account Keycloak creates, an invited one included, must
 * carry the 'user' role that a role-based Default Policy asks for.
 */
@ExtendWith(MockitoExtension.class)
class KeycloakInitializerDefaultRolesTest {

    private static final String REALM = "echno-realm";
    private static final String DEFAULT_ROLE = "default-roles-echno-realm";

    @Mock
    private Keycloak masterKeycloak;

    @Mock
    private Keycloak adminClient;

    @Mock
    private RealmResource realmResource;

    @Mock
    private RolesResource rolesResource;

    @Mock
    private RoleResource defaultRoleResource;

    @Mock
    private RoleResource userRoleResource;

    @Mock
    private KeycloakInitializerConfigurationProperties properties;

    @Mock
    private KeycloakConfig keycloakConfig;

    @Mock
    private DevFixtureProvisioner devFixtureProvisioner;

    private KeycloakInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new KeycloakInitializer(
                masterKeycloak, properties, new ObjectMapper(), keycloakConfig, devFixtureProvisioner,
                org.mockito.Mockito.mock(org.tornotron.echno_backend.common.configuration.KeycloakAdminAccounts.class));
        ReflectionTestUtils.setField(initializer, "admin", adminClient);
        ReflectionTestUtils.setField(KeycloakInitializer.class, "REALM_ID", REALM);
        when(adminClient.realm(REALM)).thenReturn(realmResource);
    }

    private void realmWithDefaultRole(String name) {
        RealmRepresentation realm = new RealmRepresentation();
        if (name != null) {
            RoleRepresentation defaultRole = new RoleRepresentation();
            defaultRole.setName(name);
            realm.setDefaultRole(defaultRole);
        }
        when(realmResource.toRepresentation()).thenReturn(realm);
    }

    private static RoleRepresentation role(String name) {
        RoleRepresentation role = new RoleRepresentation();
        role.setName(name);
        return role;
    }

    @Test
    void missingUser_isAddedToTheDefaultRole() {
        realmWithDefaultRole(DEFAULT_ROLE);
        when(realmResource.roles()).thenReturn(rolesResource);
        when(rolesResource.get(DEFAULT_ROLE)).thenReturn(defaultRoleResource);
        when(defaultRoleResource.getRealmRoleComposites())
                .thenReturn(Set.of(role("offline_access"), role("uma_authorization")));
        RoleRepresentation user = role("user");
        when(rolesResource.get("user")).thenReturn(userRoleResource);
        when(userRoleResource.toRepresentation()).thenReturn(user);

        initializer.ensureDefaultRolesIncludeUser();

        verify(defaultRoleResource).addComposites(List.of(user));
    }

    @Test
    void userAlreadyThere_isNotAddedAgain() {
        realmWithDefaultRole(DEFAULT_ROLE);
        when(realmResource.roles()).thenReturn(rolesResource);
        when(rolesResource.get(DEFAULT_ROLE)).thenReturn(defaultRoleResource);
        when(defaultRoleResource.getRealmRoleComposites())
                .thenReturn(Set.of(role("offline_access"), role("user")));

        initializer.ensureDefaultRolesIncludeUser();

        verify(defaultRoleResource, never()).addComposites(any());
    }

    @Test
    void realmWithoutADefaultRole_isLeftAlone() {
        realmWithDefaultRole(null);

        initializer.ensureDefaultRolesIncludeUser();

        verifyNoInteractions(rolesResource);
    }
}
