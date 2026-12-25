package org.tornotron.echno_backend.common.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The forced TOTP enrolment for System Admins: an admin without OTP gets CONFIGURE_TOTP, except an
 * account holding the realm role mfa-exempt (scripted staging accounts that sign in without a browser).
 */
@ExtendWith(MockitoExtension.class)
class KeycloakInitializerAdminMfaTest {

    private static final String REALM = "echno-realm";
    private static final String USER_ID = "user-1";

    @Mock private Keycloak masterKeycloak;
    @Mock private Keycloak adminClient;
    @Mock private RealmResource realmResource;
    @Mock private UsersResource usersResource;
    @Mock private UserResource userResource;
    @Mock private RoleMappingResource roleMappings;
    @Mock private RoleScopeResource realmRoles;
    @Mock private KeycloakInitializerConfigurationProperties properties;
    @Mock private KeycloakConfig keycloakConfig;
    @Mock private DevFixtureProvisioner devFixtureProvisioner;

    private KeycloakInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new KeycloakInitializer(
                masterKeycloak, properties, new ObjectMapper(), keycloakConfig, devFixtureProvisioner,
                org.mockito.Mockito.mock(org.tornotron.echno_backend.common.configuration.KeycloakAdminAccounts.class));
        ReflectionTestUtils.setField(initializer, "admin", adminClient);
        ReflectionTestUtils.setField(KeycloakInitializer.class, "REALM_ID", REALM);
        when(adminClient.realm(REALM)).thenReturn(realmResource);
        when(realmResource.users()).thenReturn(usersResource);
        when(usersResource.get(USER_ID)).thenReturn(userResource);
    }

    private void holdsRealmRoles(String... names) {
        when(userResource.roles()).thenReturn(roleMappings);
        when(roleMappings.realmLevel()).thenReturn(realmRoles);
        List<RoleRepresentation> roles = new ArrayList<>();
        for (String name : names) {
            RoleRepresentation role = new RoleRepresentation();
            role.setName(name);
            roles.add(role);
        }
        when(realmRoles.listEffective()).thenReturn(roles);
    }

    private static CredentialRepresentation credential(String type) {
        CredentialRepresentation c = new CredentialRepresentation();
        c.setType(type);
        return c;
    }

    @Test
    void adminWithoutOtp_getsConfigureTotp() {
        holdsRealmRoles("user", "default-roles-echno-realm");
        when(userResource.credentials()).thenReturn(List.of(credential("password")));
        when(userResource.toRepresentation()).thenReturn(new UserRepresentation());

        initializer.forceTotpForAdmin(USER_ID, "real-admin");

        ArgumentCaptor<UserRepresentation> updated = ArgumentCaptor.forClass(UserRepresentation.class);
        verify(userResource).update(updated.capture());
        assertThat(updated.getValue().getRequiredActions()).containsExactly("CONFIGURE_TOTP");
    }

    @Test
    void adminWithOtp_isLeftAlone() {
        holdsRealmRoles("user");
        when(userResource.credentials()).thenReturn(List.of(credential("password"), credential("otp")));

        initializer.forceTotpForAdmin(USER_ID, "enrolled-admin");

        verify(userResource, never()).update(any());
    }

    @Test
    void mfaExemptAdmin_isNeverGivenConfigureTotp() {
        holdsRealmRoles("user", "mfa-exempt");

        initializer.forceTotpForAdmin(USER_ID, "qa+smoke@fereydon.com");

        verify(userResource, never()).update(any());
        verify(userResource, never()).credentials();
    }
}
