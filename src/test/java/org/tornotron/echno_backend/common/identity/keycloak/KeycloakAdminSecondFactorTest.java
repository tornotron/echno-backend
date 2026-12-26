package org.tornotron.echno_backend.common.identity.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakAdminSecondFactor.Outcome;

/** The second factor asked of one new System Admin: the same rule the startup enrolment applies. */
class KeycloakAdminSecondFactorTest {

    private final UserResource account = mock(UserResource.class);

    private void holdsRealmRoles(String... names) {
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

    private void hasCredentials(String... types) {
        List<CredentialRepresentation> credentials = new ArrayList<>();
        for (String type : types) {
            CredentialRepresentation credential = new CredentialRepresentation();
            credential.setType(type);
            credentials.add(credential);
        }
        when(account.credentials()).thenReturn(credentials);
    }

    @Test
    void anAdminWithNoSecondFactorIsAskedToEnrolOne() {
        holdsRealmRoles("user", "default-roles-echno-realm");
        hasCredentials("password");
        UserRepresentation user = new UserRepresentation();
        user.setRequiredActions(List.of("VERIFY_EMAIL"));
        user.setEnabled(true);
        user.setEmail("admin@example.test");
        user.setUsername("admin@example.test");
        when(account.toRepresentation()).thenReturn(user);

        assertThat(KeycloakAdminSecondFactor.requireEnrolment(account)).isEqualTo(Outcome.REQUIRED);

        ArgumentCaptor<UserRepresentation> updated = ArgumentCaptor.forClass(UserRepresentation.class);
        verify(account).update(updated.capture());
        assertThat(updated.getValue().getRequiredActions()).containsExactly("VERIFY_EMAIL", "CONFIGURE_TOTP");
        assertThat(updated.getValue().isEnabled()).isNull();
        assertThat(updated.getValue().getEmail()).isNull();
        assertThat(updated.getValue().getUsername()).isNull();
    }

    @Test
    void anExemptAdminIsLeftExactlyAsToday() {
        holdsRealmRoles("user", "mfa-exempt");

        assertThat(KeycloakAdminSecondFactor.requireEnrolment(account)).isEqualTo(Outcome.EXEMPT);

        verify(account, never()).update(any());
        verify(account, never()).credentials();
    }

    @Test
    void anAdminWhoHasEnrolledIsNotAskedAgain() {
        holdsRealmRoles("user");
        hasCredentials("password", "otp");

        assertThat(KeycloakAdminSecondFactor.requireEnrolment(account)).isEqualTo(Outcome.ALREADY_ENROLLED);

        verify(account, never()).update(any());
    }

    @Test
    void anAdminAlreadyAskedIsNotAskedTwice() {
        holdsRealmRoles("user");
        hasCredentials("password");
        UserRepresentation user = new UserRepresentation();
        user.setRequiredActions(List.of("CONFIGURE_TOTP"));
        when(account.toRepresentation()).thenReturn(user);

        assertThat(KeycloakAdminSecondFactor.requireEnrolment(account)).isEqualTo(Outcome.ALREADY_REQUIRED);

        verify(account, never()).update(any());
    }
}
