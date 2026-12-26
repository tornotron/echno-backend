package org.tornotron.echno_backend.common.identity.task;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.EchnoOrgId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;

import java.util.UUID;

/**
 * Asks for a call to the identity provider once the caller's transaction commits. Echno's own change
 * takes effect at once, and nothing about the provider can fail or slow it; {@link IdentityTaskWorker}
 * makes the call afterwards. Rolled back with the caller's transaction, so a change that did not
 * happen asks for nothing.
 *
 * <p>Asking again replaces a request still waiting for the same thing, with no effect on any other. For
 * an invitation that is what keeps the order right: only the latest of a send and a revoke is ever made.
 *
 * <p>A replacement changes the kind and generation. The deduplication key fixes the other fields.
 * An attempt that began on the
 * old one cannot finish it. If a worker is making a call for the old request at that moment, the
 * replacement keeps that worker's claim and waits for the call to end, then runs after it; otherwise
 * it is due at once, even if the old one was waiting to try again.
 */
@Component
public class IdentityTaskQueue {

    enum Kind {
        REMOVE_MEMBER, END_SESSIONS, REQUIRE_SECOND_FACTOR,
        SEND_INVITATION, RESEND_INVITATION, RENEW_INVITATION, REVOKE_INVITATION,
        CREATE_ORGANIZATION, CHANGE_EMAIL,
        /**
         * No longer asked for: the role assignments are the truth and the provider keeps no copy. Kept so
         * a row an earlier release queued is still read, and finished without a call.
         */
        ASSIGN_ROLE, REMOVE_ROLE
    }

    private final JdbcTemplate jdbc;

    public IdentityTaskQueue(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Ends the person's membership at the provider. */
    public void removeMember(ExternalUserId account, EchnoOrgId organization) {
        enqueue(Kind.REMOVE_MEMBER, "member:" + account.value() + ":" + organization.value(), account, null,
                organization.value(), null);
    }

    /** Ends the person's sessions, unless they have an active employee somewhere when the time comes. */
    public void endSessionsIfNoActiveEmployee(ExternalUserId account, Long userId) {
        enqueue(Kind.END_SESSIONS, "sessions:" + account.value(), account, userId, null, null);
    }

    /**
     * Has the person set up a second sign-in factor at their next sign-in, where the provider asks for one
     * (see {@link org.tornotron.echno_backend.common.identity.AdminSecondFactor}).
     */
    public void requireSecondFactor(ExternalUserId account) {
        enqueue(Kind.REQUIRE_SECOND_FACTOR, "second-factor:" + account.value(), account, null, null, null);
    }

    /**
     * Creates the organization at the provider and records which one it is. Asked for before the first
     * invitation to it, so the worker, which runs requests oldest first, makes it before the send.
     */
    public void createOrganization(EchnoOrgId organization) {
        insert(Kind.CREATE_ORGANIZATION, "organization:" + organization.value(), null, null, organization.value(),
                null, null, null);
    }

    /** Sends the invitation's link. */
    public void sendInvitation(UUID invitation) {
        enqueueInvitation(Kind.SEND_INVITATION, invitation);
    }

    /** Sends the same link again, keeping its expiry. */
    public void resendInvitation(UUID invitation) {
        enqueueInvitation(Kind.RESEND_INVITATION, invitation);
    }

    /** Replaces the link with a new one carrying the invitation's new expiry. */
    public void renewInvitation(UUID invitation) {
        enqueueInvitation(Kind.RENEW_INVITATION, invitation);
    }

    /** Stops the link working. Replaces a send still waiting, so a link revoked before it went never goes. */
    public void revokeInvitation(UUID invitation) {
        enqueueInvitation(Kind.REVOKE_INVITATION, invitation);
    }

    /**
     * Changes the person's sign-in address at the provider, then Echno's record of it, for an approved
     * email change request. See {@link EmailChangeDelivery}.
     */
    public void changeEmail(UUID request) {
        insert(Kind.CHANGE_EMAIL, "email-change:" + request, null, null, null, null, null, request);
    }

    /** One pending request per invitation, so only the latest of a send, resend, renew or revoke is made. */
    private void enqueueInvitation(Kind kind, UUID invitation) {
        insert(kind, "invitation:" + invitation, null, null, null, null, invitation, null);
    }

    private void enqueue(Kind kind, String dedupeKey, ExternalUserId account, @Nullable Long userId,
                         @Nullable Long organizationId, @Nullable String role) {
        insert(kind, dedupeKey, account.value(), userId, organizationId, role, null, null);
    }

    private void insert(Kind kind, String dedupeKey, @Nullable String account, @Nullable Long userId,
                        @Nullable Long organizationId, @Nullable String role, @Nullable UUID invitation,
                        @Nullable UUID emailChange) {
        jdbc.update("""
                INSERT INTO identity_task (id, kind, dedupe_key, account, user_id, organization_id, org_role,
                                           invitation_id, email_change_id, status, attempts, next_attempt_at,
                                           created_at)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, now(), now())
                ON CONFLICT (dedupe_key) WHERE status = 'PENDING' DO UPDATE
                SET kind = excluded.kind, generation = identity_task.generation + 1,
                    attempts = 0, last_error = NULL,
                    next_attempt_at = CASE
                        WHEN identity_task.claim_id IS NOT NULL AND identity_task.next_attempt_at > now()
                            THEN identity_task.next_attempt_at
                        ELSE now() END
                """, kind.name(), dedupeKey, account, userId, organizationId, role, invitation, emailChange);
    }
}
