package org.tornotron.echno_backend.common.identity.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.identity.AdminSecondFactor;
import org.tornotron.echno_backend.common.identity.EchnoOrgId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityCapabilities;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.OrgRoleGroups;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

/** The queue on CockroachDB, against a provider that fails when told to. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({IdentityTaskQueue.class, IdentityTaskWorker.class})
class IdentityTaskQueueIT extends AbstractIntegrationTest {

    private static final EchnoOrgId ORGANIZATION = new EchnoOrgId(987_654L);

    @Autowired
    private EntityManager em;

    @Autowired
    private IdentityTaskQueue queue;

    @Autowired
    private IdentityTaskWorker worker;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private IdentityProvider provider;

    @MockitoBean
    private InvitationDelivery invitations;

    @MockitoBean
    private EmailChangeDelivery emailChanges;

    private final OrgRoleGroups roleGroups = org.mockito.Mockito.mock(OrgRoleGroups.class);

    private final AdminSecondFactor secondFactor = org.mockito.Mockito.mock(AdminSecondFactor.class);

    private ExternalUserId account;

    @BeforeEach
    void anAccountAndAnEmptyQueue() {
        jdbc.update("DELETE FROM identity_task");
        account = new ExternalUserId("subject-" + UUID.randomUUID());
        when(provider.capabilities()).thenReturn(new IdentityCapabilities(Optional.empty(), Optional.of(roleGroups),
                Optional.empty(), Optional.of(secondFactor)));
    }

    @AfterEach
    void leaveTheQueueEmpty() {
        jdbc.update("DELETE FROM identity_task");
    }

    private void makeItDueAgain() {
        jdbc.update("UPDATE identity_task SET next_attempt_at = now() - INTERVAL '1 second' WHERE status = 'PENDING'");
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM identity_task", String.class);
    }

    @Test
    void aCallThatWorksRunsOnceAndIsFinished() {
        queue.removeMember(account, ORGANIZATION);

        worker.runDue();
        worker.runDue();

        verify(provider, times(1)).removeMember(account, ORGANIZATION);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aCallThatFailsIsTriedAgainLaterAndRecordsWhy() {
        doThrow(new IllegalStateException("provider down")).when(provider).removeMember(any(), any());
        queue.removeMember(account, ORGANIZATION);

        worker.runDue();
        worker.runDue();

        verify(provider, times(1)).removeMember(account, ORGANIZATION);
        assertThat(status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM identity_task", String.class)).contains("provider down");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > now() FROM identity_task", Boolean.class)).isTrue();

        reset(provider);
        makeItDueAgain();
        worker.runDue();

        verify(provider, times(1)).removeMember(account, ORGANIZATION);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aCallThatNeverWorksStopsAfterAWhile() {
        doThrow(new IllegalStateException("provider down")).when(provider).removeMember(any(), any());
        queue.removeMember(account, ORGANIZATION);
        jdbc.update("UPDATE identity_task SET attempts = ?", IdentityTaskWorker.MOST_ATTEMPTS - 1);

        worker.runDue();

        assertThat(status()).isEqualTo("FAILED");
    }

    @Test
    void anEmailChangeIsHandedToItsDelivery() {
        UUID request = UUID.randomUUID();
        queue.changeEmail(request);

        worker.runDue();

        verify(emailChanges).apply(request);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void anEmailChangeThatNeverWorksIsGivenUpOnTheRequest() {
        UUID request = UUID.randomUUID();
        doThrow(new IllegalStateException("provider down")).when(emailChanges).apply(request);
        queue.changeEmail(request);
        jdbc.update("UPDATE identity_task SET attempts = ?", IdentityTaskWorker.MOST_ATTEMPTS - 1);

        worker.runDue();

        assertThat(status()).isEqualTo("FAILED");
        verify(emailChanges).giveUp(org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.contains("provider down"));
    }

    @Test
    void aRequestThatCannotBeClosedKeepsItsTaskForTheNextPass() {
        UUID request = UUID.randomUUID();
        doThrow(new IllegalStateException("provider down")).when(emailChanges).apply(request);
        doThrow(new IllegalStateException("database busy")).doNothing().when(emailChanges)
                .giveUp(org.mockito.ArgumentMatchers.eq(request), org.mockito.ArgumentMatchers.anyString());
        queue.changeEmail(request);
        jdbc.update("UPDATE identity_task SET attempts = ?", IdentityTaskWorker.MOST_ATTEMPTS - 1);

        worker.runDue();

        assertThat(status()).isEqualTo("PENDING");

        jdbc.update("UPDATE identity_task SET next_attempt_at = now()");
        worker.runDue();

        assertThat(status()).isEqualTo("FAILED");
        verify(emailChanges, times(2)).giveUp(org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void theWaitGrowsAndStopsGrowing() {
        assertThat(IdentityTaskWorker.waitAfter(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(IdentityTaskWorker.waitAfter(2)).isEqualTo(Duration.ofMinutes(1));
        assertThat(IdentityTaskWorker.waitAfter(29)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void askingTwiceForTheSameThingIsOneCall() {
        queue.removeMember(account, ORGANIZATION);
        queue.removeMember(account, ORGANIZATION);

        worker.runDue();

        verify(provider, times(1)).removeMember(account, ORGANIZATION);
    }

    @Test
    void aRowDeliveredTwiceByTwoReplicasIsClaimedOnce() {
        queue.removeMember(account, ORGANIZATION);
        jdbc.update("UPDATE identity_task SET next_attempt_at = now() + INTERVAL '1 hour'");

        worker.runDue();

        verify(provider, never()).removeMember(any(), any());
    }

    @Test
    void theLastOfASendAndARevokeIsWhatTheProviderHears() {
        UUID invitation = UUID.randomUUID();
        queue.sendInvitation(invitation);
        queue.revokeInvitation(invitation);

        worker.runDue();

        verify(invitations, never()).send(any());
        verify(invitations, times(1)).revoke(invitation);
    }

    @Test
    void differentInvitationsDoNotReplaceEachOther() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        queue.sendInvitation(first);
        queue.sendInvitation(second);

        worker.runDue();

        verify(invitations, times(1)).send(first);
        verify(invitations, times(1)).send(second);
    }

    /** A role row an earlier release queued, as it left it. */
    private void aRoleRowQueuedByAnEarlierRelease(String kind) {
        jdbc.update("""
                INSERT INTO identity_task (id, kind, dedupe_key, account, organization_id, org_role, status, attempts,
                                           next_attempt_at, created_at)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 'HR_ADMIN', 'PENDING', 0, now(), now())
                """, kind, "role:" + account.value() + ":" + ORGANIZATION.value() + ":HR_ADMIN:" + kind,
                account.value(), ORGANIZATION.value());
    }

    @Test
    void aRoleRowFromAnEarlierReleaseIsFinishedWithNoCall() {
        aRoleRowQueuedByAnEarlierRelease("ASSIGN_ROLE");
        aRoleRowQueuedByAnEarlierRelease("REMOVE_ROLE");

        worker.runDue();

        assertThat(jdbc.queryForList("SELECT status FROM identity_task", String.class)).containsExactly("DONE", "DONE");
        verifyNoInteractions(roleGroups);
        verify(provider, never()).removeMember(any(), any());
    }

    @Test
    void aKindALaterReleaseAddedIsLeftForItAndThePassGoesOn() {
        jdbc.update("""
                INSERT INTO identity_task (id, kind, dedupe_key, account, status, attempts, next_attempt_at, created_at)
                VALUES (gen_random_uuid(), 'A_LATER_KIND', ?, ?, 'PENDING', 0, now(), now() - INTERVAL '1 minute')
                """, "later:" + account.value(), account.value());
        queue.removeMember(account, ORGANIZATION);

        worker.runDue();

        verify(provider, times(1)).removeMember(account, ORGANIZATION);
        assertThat(jdbc.queryForObject("SELECT status FROM identity_task WHERE kind = 'A_LATER_KIND'", String.class))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempts FROM identity_task WHERE kind = 'A_LATER_KIND'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT claim_id IS NULL FROM identity_task WHERE kind = 'A_LATER_KIND'",
                Boolean.class)).isTrue();
    }

    @Test
    void aSecondFactorIsRequiredOfTheAccount() {
        queue.requireSecondFactor(account);

        worker.runDue();

        verify(secondFactor, times(1)).requireEnrolment(account);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aSecondFactorTheProviderRefusesIsTriedAgain() {
        doThrow(new IllegalStateException("keycloak down")).when(secondFactor).requireEnrolment(account);
        queue.requireSecondFactor(account);

        worker.runDue();

        assertThat(status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT last_error FROM identity_task", String.class)).contains("keycloak down");

        reset(secondFactor);
        makeItDueAgain();
        worker.runDue();

        verify(secondFactor, times(1)).requireEnrolment(account);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aProviderWithNoSecondFactorFinishesTheRequestWithNoCall() {
        when(provider.capabilities()).thenReturn(IdentityCapabilities.none());
        queue.requireSecondFactor(account);

        worker.runDue();

        assertThat(status()).isEqualTo("DONE");
        verifyNoInteractions(secondFactor);
    }

    @Test
    void aRolledBackTransactionAsksForNothing() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            queue.removeMember(account, ORGANIZATION);
            status.setRollbackOnly();
        });
        worker.runDue();

        verify(provider, never()).removeMember(any(), any());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_task", Integer.class)).isZero();
    }

    @Test
    void sessionsEndOnlyWhenNoActiveEmployeeRemains() {
        Long[] ids = new Long[3];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            AccessFixtures fixtures = new AccessFixtures(em);
            Organization org = fixtures.organization("Sessions " + UUID.randomUUID());
            Employee person = fixtures.employee(org, "sessions-" + UUID.randomUUID());
            ids[0] = org.getId();
            ids[1] = person.getId();
            ids[2] = person.getUser().getId();
        });
        try {
            queue.endSessionsIfNoActiveEmployee(account, ids[2]);
            worker.runDue();
            verify(provider, never()).endSessions(any());

            jdbc.update("UPDATE employee SET status = 'resigned' WHERE id = ?", ids[1]);
            queue.endSessionsIfNoActiveEmployee(account, ids[2]);
            worker.runDue();
            verify(provider, times(1)).endSessions(account);
        } finally {
            jdbc.update("DELETE FROM employee WHERE id = ?", ids[1]);
            jdbc.update("DELETE FROM users_table WHERE id = ?", ids[2]);
            jdbc.update("DELETE FROM organization WHERE id = ?", ids[0]);
        }
    }

    // #1117: a request replaced before its claim, or while a worker is making the call for it.

    private Long generation() {
        return jdbc.queryForObject("SELECT generation FROM identity_task WHERE status = 'PENDING'", Long.class);
    }

    @Test
    void aRequestReplacedAfterTheBatchWasReadIsMadeAsReplaced() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        queue.sendInvitation(first);
        queue.sendInvitation(second);
        jdbc.update("UPDATE identity_task SET created_at = created_at + INTERVAL '1 minute' WHERE invitation_id = ?",
                second);
        // While the first call of the pass is made, Echno revokes the second invitation: the pass has
        // already read the send, but must make the revoke.
        doAnswer(call -> {
            queue.revokeInvitation(second);
            return null;
        }).when(invitations).send(first);

        worker.runDue();

        verify(invitations, never()).send(second);
        verify(invitations, times(1)).revoke(second);
        assertThat(jdbc.queryForList("SELECT status FROM identity_task", String.class)).containsOnly("DONE");
    }

    @Test
    void aReplacementDuringACallWaitsForItAndRunsAfterIt() {
        UUID invitation = UUID.randomUUID();
        queue.sendInvitation(invitation);
        doAnswer(call -> {
            queue.revokeInvitation(invitation);
            // Another replica's pass while this call is still going: the row is held, so nothing runs.
            worker.runDue();
            verify(invitations, never()).revoke(any());
            return null;
        }).when(invitations).send(invitation);

        worker.runDue();

        assertThat(status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT kind FROM identity_task", String.class)).isEqualTo("REVOKE_INVITATION");
        assertThat(jdbc.queryForObject("SELECT attempts FROM identity_task", Integer.class)).isZero();
        assertThat(generation()).isEqualTo(1L);

        worker.runDue();

        InOrder order = inOrder(invitations);
        order.verify(invitations).send(invitation);
        order.verify(invitations).revoke(invitation);
        verify(invitations, times(1)).send(any());
        verify(invitations, times(1)).revoke(any());
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aReplacementDuringACallThatFailsRunsAtOnceWithItsOwnAttempts() {
        UUID invitation = UUID.randomUUID();
        queue.sendInvitation(invitation);
        doAnswer(call -> {
            queue.revokeInvitation(invitation);
            throw new IllegalStateException("provider down");
        }).when(invitations).send(invitation);

        worker.runDue();

        assertThat(status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempts FROM identity_task", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT last_error FROM identity_task", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT next_attempt_at <= now() FROM identity_task", Boolean.class)).isTrue();

        worker.runDue();

        verify(invitations, times(1)).revoke(invitation);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void aReplacementOfARequestWaitingToRetryIsDueAtOnce() {
        UUID invitation = UUID.randomUUID();
        doThrow(new IllegalStateException("provider down")).when(invitations).send(any());
        queue.sendInvitation(invitation);
        worker.runDue();
        assertThat(jdbc.queryForObject("SELECT next_attempt_at > now() FROM identity_task", Boolean.class)).isTrue();

        queue.revokeInvitation(invitation);
        worker.runDue();

        verify(invitations, times(1)).revoke(invitation);
        assertThat(status()).isEqualTo("DONE");
    }

    @Test
    void anExpiredAttemptCannotRescheduleTheNewWorkersCompletedRequest() {
        queue.removeMember(account, ORGANIZATION);
        var first = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call -> {
            if (first.getAndSet(false)) {
                makeItDueAgain();
                worker.runDue();
                assertThat(status()).isEqualTo("DONE");
                throw new IllegalStateException("first attempt timed out");
            }
            return null;
        }).when(provider).removeMember(account, ORGANIZATION);

        worker.runDue();

        verify(provider, times(2)).removeMember(account, ORGANIZATION);
        assertThat(status()).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT last_error FROM identity_task", String.class)).isNull();
    }

    @Test
    void aRevokeWaitsForTheInvitationSendToReturn() {
        UUID invitation = UUID.randomUUID();
        queue.sendInvitation(invitation);
        doAnswer(call -> {
            queue.revokeInvitation(invitation);
            worker.runDue();
            verify(invitations, never()).revoke(invitation);
            return null;
        }).when(invitations).send(invitation);

        worker.runDue();
        assertThat(status()).isEqualTo("PENDING");
        worker.runDue();

        InOrder order = inOrder(invitations);
        order.verify(invitations).send(invitation);
        order.verify(invitations).revoke(invitation);
        order.verifyNoMoreInteractions();
        assertThat(status()).isEqualTo("DONE");
    }
}
