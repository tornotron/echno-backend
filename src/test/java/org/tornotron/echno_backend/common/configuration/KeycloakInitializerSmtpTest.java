package org.tornotron.echno_backend.common.configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.RealmRepresentation;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The realm SMTP reconcile: applied when keycloak.smtp.host is set, and nothing touched otherwise. */
@ExtendWith(MockitoExtension.class)
class KeycloakInitializerSmtpTest {

    private static final String REALM = "echno-realm";

    @Mock
    private Keycloak masterKeycloak;

    @Mock
    private Keycloak adminClient;

    @Mock
    private RealmResource realmResource;

    @Mock
    private KeycloakInitializerConfigurationProperties properties;

    @Mock
    private KeycloakConfig keycloakConfig;

    @Mock
    private DevFixtureProvisioner devFixtureProvisioner;

    private KeycloakInitializer initializer(String host, String from) {
        KeycloakInitializer initializer = new KeycloakInitializer(
                masterKeycloak, properties, new ObjectMapper(), keycloakConfig, devFixtureProvisioner,
                org.mockito.Mockito.mock(org.tornotron.echno_backend.common.configuration.KeycloakAdminAccounts.class));
        ReflectionTestUtils.setField(initializer, "admin", adminClient);
        ReflectionTestUtils.setField(KeycloakInitializer.class, "REALM_ID", REALM);
        ReflectionTestUtils.setField(initializer, "smtpHost", host);
        ReflectionTestUtils.setField(initializer, "smtpPort", 1025);
        ReflectionTestUtils.setField(initializer, "smtpFrom", from);
        ReflectionTestUtils.setField(initializer, "smtpFromDisplayName", "Echno staging");
        return initializer;
    }

    @Test
    void blankHost_leavesTheRealmAlone() {
        initializer("", "no-reply@echno.in").syncRealmSmtp();

        verifyNoInteractions(adminClient);
    }

    @Test
    void blankSender_leavesTheRealmAlone() {
        initializer("echno-mailpit", " ").syncRealmSmtp();

        verifyNoInteractions(adminClient);
    }

    @Test
    void host_setsPlainSmtpOnTheRealm() {
        RealmRepresentation live = new RealmRepresentation();
        when(adminClient.realm(REALM)).thenReturn(realmResource);
        when(realmResource.toRepresentation()).thenReturn(live);

        initializer(" echno-mailpit ", "no-reply@echno.in").syncRealmSmtp();

        ArgumentCaptor<RealmRepresentation> updated = ArgumentCaptor.forClass(RealmRepresentation.class);
        verify(realmResource).update(updated.capture());
        assertThat(updated.getValue().getSmtpServer()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "host", "echno-mailpit", "port", "1025", "from", "no-reply@echno.in",
                "fromDisplayName", "Echno staging", "auth", "false", "ssl", "false", "starttls", "false"));
    }

    @Test
    void unchangedSettings_areNotWrittenAgain() {
        RealmRepresentation live = new RealmRepresentation();
        live.setSmtpServer(Map.of("host", "echno-mailpit", "port", "1025", "from", "no-reply@echno.in",
                "fromDisplayName", "Echno staging", "auth", "false", "ssl", "false", "starttls", "false"));
        when(adminClient.realm(REALM)).thenReturn(realmResource);
        when(realmResource.toRepresentation()).thenReturn(live);

        initializer("echno-mailpit", "no-reply@echno.in").syncRealmSmtp();

        verify(realmResource, never()).update(any());
    }
}
