package org.tornotron.echno_backend.common.identity.workos;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.tornotron.echno_backend.common.identity.EchnoOrgId;
import org.tornotron.echno_backend.common.identity.ExternalInvitationId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two stacks in one WorkOS environment, told apart by the prefix on an organization's
 * {@code external_id}. Both number their organizations from 1, so without it the second stack adopts
 * the first one's organization and every membership in it.
 */
class WorkOsOrganizationExternalIdPrefixTest {

    private static final EchnoOrgId ORGANIZATION = new EchnoOrgId(1L);
    private static final Duration A_WEEK = Duration.ofDays(7);

    private final WorkOsStub stub = new WorkOsStub();
    private final WorkOsApi api = WorkOsApi.create(stub.settings(),
            new RetryAfterInterceptor(3, Duration.ofSeconds(1), d -> { }));
    private final WorkOsIdentityProvider unprefixed = new WorkOsIdentityProvider(api, Clock.systemUTC(), d -> { });
    private final WorkOsIdentityProvider prefixed = new WorkOsIdentityProvider(api, Clock.systemUTC(), d -> { }, "k8s-");

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void withNoPrefixTheExternalIdIsTheBareEchnoId() {
        unprefixed.createOrganization(ORGANIZATION, "Example Organization");

        assertThat(api.organizationByExternalId("1")).get()
                .extracting(WorkOsApi.Organization::externalId).isEqualTo("1");
        assertThat(api.organizationByExternalId("k8s-1")).isEmpty();
    }

    @Test
    void withAPrefixTheExternalIdCarriesIt() {
        prefixed.createOrganization(ORGANIZATION, "Example Organization");

        assertThat(api.organizationByExternalId("k8s-1")).get()
                .extracting(WorkOsApi.Organization::externalId).isEqualTo("k8s-1");
        assertThat(api.organizationByExternalId("1")).isEmpty();
    }

    @Test
    void aPrefixedStackCreatesItsOwnOrganizationBesideAnUnprefixedOneWithTheSameEchnoId() {
        String first = unprefixed.createOrganization(ORGANIZATION, "First Stack").value();

        String second = prefixed.createOrganization(ORGANIZATION, "Second Stack").value();

        assertThat(second).isNotEqualTo(first);
        assertThat(prefixed.createOrganization(ORGANIZATION, "Second Stack").value()).isEqualTo(second);
    }

    @Test
    void theSameAddressCanBeInvitedOnBothStacks() {
        unprefixed.createOrganization(ORGANIZATION, "First Stack");
        unprefixed.invite("invited@example.test", ORGANIZATION, null, A_WEEK);
        String second = prefixed.createOrganization(ORGANIZATION, "Second Stack").value();

        ExternalInvitationId invitation = prefixed.invite("invited@example.test", ORGANIZATION, null, A_WEEK);

        assertThat(api.invitation(invitation.value()))
                .get().extracting(WorkOsApi.Invitation::organizationId).isEqualTo(second);
    }

    @Test
    void removingAMemberOnOneStackLeavesTheOtherStacksMembership() {
        unprefixed.createOrganization(ORGANIZATION, "First Stack");
        prefixed.createOrganization(ORGANIZATION, "Second Stack");
        ExternalUserId user = new ExternalUserId(stub.addUser("member@example.test", true, "Member", null));
        unprefixed.addMember(user, ORGANIZATION);
        prefixed.addMember(user, ORGANIZATION);

        prefixed.removeMember(user, ORGANIZATION);

        assertThat(stub.isActiveMember(user.value(), "1")).isTrue();
        assertThat(stub.isActiveMember(user.value(), "k8s-1")).isFalse();
    }

    @Test
    void deletingAnOrganizationOnOneStackLeavesTheOtherStacksOrganization() {
        unprefixed.createOrganization(ORGANIZATION, "First Stack");
        prefixed.createOrganization(ORGANIZATION, "Second Stack");

        prefixed.deleteOrganization(ORGANIZATION);

        assertThat(api.organizationByExternalId("1")).isPresent();
        assertThat(api.organizationByExternalId("k8s-1")).isEmpty();
    }

    @Test
    void thePrefixBindsFromItsPropertyAndDefaultsToEmpty() {
        Map<String, String> properties = new HashMap<>(Map.of(
                "echno.identity.workos.api-key", "sk_test_bind",
                "echno.identity.workos.client-id", "client_bind",
                "echno.identity.workos.api-url", "https://api.workos.example"));

        assertThat(bind(properties).organizationExternalIdPrefix()).isEmpty();

        properties.put("echno.identity.workos.organization-external-id-prefix", " k8s- ");
        assertThat(bind(properties).organizationExternalIdPrefix()).isEqualTo("k8s-");
    }

    @Test
    void aPrefixWithCharactersOutsideTheSafeSetIsRefused() {
        assertThatThrownBy(() -> new WorkOsSettings("k", "c", URI.create("https://api.workos.example"), "k8s/1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("organization-external-id-prefix");
    }

    @Test
    void aPrefixEndingInADigitIsRefusedSoNoTwoStacksCanShareAnExternalId() {
        // "k8s1" with organization 2 and "k8s" with organization 12 would both be "k8s12".
        assertThatThrownBy(() -> new WorkOsSettings("k", "c", URI.create("https://api.workos.example"), "k8s1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not ending in a digit");
        assertThat(new WorkOsSettings("k", "c", URI.create("https://api.workos.example"), "k8s")
                .organizationExternalIdPrefix()).isEqualTo("k8s");
    }

    private static WorkOsSettings bind(Map<String, String> properties) {
        return new Binder(new MapConfigurationPropertySource(properties))
                .bind("echno.identity.workos", WorkOsSettings.class)
                .get();
    }
}
