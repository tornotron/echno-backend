package org.tornotron.echno_backend.invitation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.identity.AdminSecondFactor;
import org.tornotron.echno_backend.common.identity.ExternalInvitationId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityCapabilities;
import org.tornotron.echno_backend.common.identity.IdentityTokenMapper;
import org.tornotron.echno_backend.common.identity.Principal;
import org.tornotron.echno_backend.common.identity.SignInMethod;
import org.tornotron.echno_backend.common.identity.fake.FakeIdentityProvider;
import org.tornotron.echno_backend.common.identity.task.AdminSecondFactorOnGrant;
import org.tornotron.echno_backend.common.identity.task.IdentityTaskWorker;
import org.tornotron.echno_backend.invitation.dto.InvitationRoleDto;

/**
 * Accepting an invitation that holds System Admin asks for the person's second factor at once, on a
 * provider that asks for one, so the new admin's first sign-ins are not without it until a restart.
 */
@Import({AdminSecondFactorOnGrant.class, IdentityTaskWorker.class})
class InvitationSecondFactorIT extends InvitationITSupport {

    /** One address per test: the fake provider is shared by every test in the context. */
    private final String invited = "invited.admin." + System.nanoTime() + "@example.test";

    private final AdminSecondFactor secondFactor = mock(AdminSecondFactor.class);

    @MockitoSpyBean
    private FakeIdentityProvider spied;

    @Autowired
    private IdentityLinkService links;
    @Autowired
    private IdentityTokenMapper mapper;
    @Autowired
    private IdentityTaskWorker worker;

    @BeforeEach
    void aProviderThatAsksForASecondFactor() {
        doReturn(new IdentityCapabilities(Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(secondFactor))).when(spied).capabilities();
        reconciler.reconcile(organization.getId());
    }

    private ExternalUserId accepted(InvitationRoleDto role) {
        signedInAs(OrgRole.SYSTEM_ADMIN);
        UUID id = invitations.invite(invitation(invited, role)).id();
        delivery.send(id);
        return provider.acceptInvitation(new ExternalInvitationId(providerIdOf(id)), invited);
    }

    private List<String> requestsFor(ExternalUserId account) {
        em.flush();
        return jdbc.queryForList("SELECT kind FROM identity_task WHERE account = ? AND status = 'PENDING'",
                String.class, account.value());
    }

    @Test
    void anInvitationHoldingSystemAdminAsksForTheSecondFactorOnAcceptance() {
        ExternalUserId account = accepted(new InvitationRoleDto(role("system-admin"), null));

        assertThat(links.reconcile(new Principal(mapper.issuer(), account.value(), invited, SignInMethod.UNKNOWN)))
                .isPresent();

        assertThat(requestsFor(account)).containsExactly("REQUIRE_SECOND_FACTOR");
        worker.runDue();
        verify(secondFactor).requireEnrolment(account);
    }

    @Test
    void anInvitationHoldingAnotherRoleAsksForNothing() {
        ExternalUserId account = accepted(new InvitationRoleDto(role("site-engineer"), null));

        assertThat(links.reconcile(new Principal(mapper.issuer(), account.value(), invited, SignInMethod.UNKNOWN)))
                .isPresent();

        assertThat(requestsFor(account)).isEmpty();
    }
}
