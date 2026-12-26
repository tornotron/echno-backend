package org.tornotron.echno_backend.common.identity.task;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.AdminSecondFactor;
import org.tornotron.echno_backend.common.identity.EchnoOrgId;
import org.tornotron.echno_backend.common.identity.ExternalOrgId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.common.identity.task.IdentityTaskQueue.Kind;

/**
 * Makes the calls {@link IdentityTaskQueue} asked for. Each call runs outside any transaction, after
 * claiming its row with a single statement, so two replicas do not both make it and a replica that dies
 * mid-call only delays it. A call that fails is tried again with a growing wait, and every call here is
 * safe to repeat, so a claim that ran out while the call was still going does no harm.
 *
 * <p>The claim returns the request as it stands at that moment, never as an earlier read saw it, so a
 * request replaced between the two is made as replaced. While a claim is held nobody else takes the row,
 * and a replacement made meanwhile waits for the call to end and then runs, so calls for one thing reach
 * the provider one at a time and the latest last. Finishing or retrying applies only to the claim and
 * generation the attempt began with.
 *
 * <p>{@code echno.identity.tasks.enabled=false} stops the schedule, which the test suite does; a test
 * calls {@link #runDue()} itself.
 */
@Component
@Slf4j
public class IdentityTaskWorker {

    /** Long enough for one call to finish, which the provider clients bound far below this. */
    private static final Duration CLAIM = Duration.ofMinutes(5);
    private static final Duration FIRST_WAIT = Duration.ofSeconds(30);
    private static final Duration LONGEST_WAIT = Duration.ofHours(1);
    /** About a day of trying, at the longest wait. After that a person should look at it. */
    static final int MOST_ATTEMPTS = 30;
    private static final int BATCH = 50;
    private static final int ERROR_LENGTH = 500;
    private static final int FINISHED_ROWS_KEPT_DAYS = 30;

    /**
     * A claimed request: {@code attempts} counts this one, {@code claim} names it. {@code kind} is null
     * for a kind a later release added, named by {@code kindName}.
     */
    private record Task(UUID id, UUID claim, long generation, Kind kind, String account, Long userId,
                        Long organizationId, String role, int attempts, UUID invitation, UUID emailChange,
                        String kindName) {
    }

    private final JdbcTemplate jdbc;
    private final IdentityProvider provider;
    private final ObjectProvider<InvitationDelivery> invitations;
    private final ObjectProvider<IdentityLinks> links;
    private final ObjectProvider<EmailChangeDelivery> emailChanges;
    private final boolean enabled;

    public IdentityTaskWorker(JdbcTemplate jdbc, IdentityProvider provider, ObjectProvider<InvitationDelivery> invitations,
                              ObjectProvider<IdentityLinks> links, ObjectProvider<EmailChangeDelivery> emailChanges,
                              @Value("${echno.identity.tasks.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.provider = provider;
        this.invitations = invitations;
        this.links = links;
        this.emailChanges = emailChanges;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${echno.identity.tasks.poll-ms:30000}")
    void onSchedule() {
        if (!enabled) {
            return;
        }
        try {
            runDue();
        } catch (RuntimeException e) {
            log.error("Identity task pass failed; the next one tries again", e);
        }
    }

    /**
     * One pass over everything due, oldest first. Requests made in one transaction share a time, so
     * among those an organization is created before anything is sent to it.
     */
    public void runDue() {
        List<UUID> due = jdbc.queryForList("""
                SELECT id FROM identity_task
                WHERE status = 'PENDING' AND next_attempt_at <= now()
                ORDER BY created_at, CASE kind WHEN 'CREATE_ORGANIZATION' THEN 0 ELSE 1 END
                LIMIT ?
                """, UUID.class, BATCH);
        for (UUID id : due) {
            claim(id).ifPresent(task -> {
                if (task.kind() == null) {
                    leaveForALaterRelease(task);
                } else {
                    run(task);
                }
            });
        }
        jdbc.update("DELETE FROM identity_task WHERE status <> 'PENDING' AND finished_at < now() - (? * INTERVAL '1 day')",
                FINISHED_ROWS_KEPT_DAYS);
    }

    /** Takes the row if it is still due, and returns the request it holds now. */
    private Optional<Task> claim(UUID id) {
        return jdbc.query("""
                UPDATE identity_task
                SET attempts = attempts + 1, next_attempt_at = now() + (? * INTERVAL '1 second'),
                    claim_id = gen_random_uuid()
                WHERE id = ? AND status = 'PENDING' AND next_attempt_at <= now()
                RETURNING id, claim_id, generation, kind, account, user_id, organization_id, org_role, attempts,
                          invitation_id, email_change_id
                """, (row, index) -> new Task(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                row.getLong(3), kindOf(row.getString(4)), row.getString(5), row.getObject(6, Long.class),
                row.getObject(7, Long.class), row.getString(8), row.getInt(9), row.getObject(10, UUID.class),
                row.getObject(11, UUID.class), row.getString(4)),
                CLAIM.toSeconds(), id).stream().findFirst();
    }

    private static Kind kindOf(String name) {
        try {
            return Kind.valueOf(name);
        } catch (IllegalArgumentException later) {
            return null;
        }
    }

    /**
     * A kind this release does not know was queued by a later one, as can happen while replicas of two
     * releases share the queue during a rollout or after a rollback. Handing the row back untouched, due
     * once the claim would have run out, keeps it for a worker that knows it and lets this pass go on to
     * the rest.
     */
    private void leaveForALaterRelease(Task task) {
        log.warn("Identity task {} has kind {}, which this release does not know; left for one that does",
                task.id(), task.kindName());
        jdbc.update("""
                UPDATE identity_task SET claim_id = NULL, attempts = attempts - 1
                WHERE id = ? AND claim_id = ?
                """, task.id(), task.claim());
    }

    private void run(Task task) {
        try {
            call(task);
            finish(task, "DONE", null);
        } catch (RuntimeException e) {
            fail(task, e);
        }
    }

    private void call(Task task) {
        switch (task.kind()) {
            case SEND_INVITATION -> invitations.getObject().send(task.invitation());
            case RESEND_INVITATION -> invitations.getObject().resend(task.invitation());
            case RENEW_INVITATION -> invitations.getObject().renew(task.invitation());
            case REVOKE_INVITATION -> invitations.getObject().revoke(task.invitation());
            case CREATE_ORGANIZATION -> createOrganization(task.organizationId());
            case CHANGE_EMAIL -> emailChanges.getObject().apply(task.emailChange());
            default -> callForAccount(task);
        }
    }

    /** Repeat-safe at the provider, which finds an organization it already has by Echno's id. */
    private void createOrganization(Long organization) {
        String name = jdbc.queryForObject("SELECT organization_name FROM organization WHERE id = ?",
                String.class, organization);
        ExternalOrgId created = provider.createOrganization(new EchnoOrgId(organization), name);
        links.getObject().linkOrganization(created, organization);
    }

    private void callForAccount(Task task) {
        ExternalUserId account = new ExternalUserId(task.account());
        switch (task.kind()) {
            case REMOVE_MEMBER -> provider.removeMember(account, new EchnoOrgId(task.organizationId()));
            case END_SESSIONS -> {
                if (!hasActiveEmployee(task.userId())) {
                    provider.endSessions(account);
                }
            }
            case REQUIRE_SECOND_FACTOR -> requireSecondFactor(task, account);
            case ASSIGN_ROLE, REMOVE_ROLE -> log.info("Identity task {} {} for {} in organization {} was queued by an "
                    + "earlier release; the provider keeps no copy of roles now, so it is finished without a call",
                    task.kind(), task.id(), task.role(), task.organizationId());
            default -> throw new IllegalStateException("Not an account task: " + task.kind());
        }
    }

    /**
     * A failure is logged as an error on every attempt, since until it works a new System Admin can sign
     * in without a second factor. The row is tried again, and the startup enrolment covers every System
     * Admin in any case.
     */
    private void requireSecondFactor(Task task, ExternalUserId account) {
        Optional<AdminSecondFactor> secondFactor = provider.capabilities().adminSecondFactor();
        if (secondFactor.isEmpty()) {
            return;
        }
        try {
            secondFactor.get().requireEnrolment(account);
        } catch (RuntimeException e) {
            log.error("Could not require a second factor of account {} (attempt {}); tried again later, and the "
                    + "next startup enrolment covers it: {}", account.value(), task.attempts(), e.getMessage());
            throw e;
        }
    }

    private boolean hasActiveEmployee(Long userId) {
        Integer active = jdbc.queryForObject("""
                SELECT count(*) FROM employee WHERE user_id = ? AND status IN ('active', 'onLeave', 'probation')
                """, Integer.class, userId);
        return active != null && active > 0;
    }

    /**
     * Applies only if this attempt still holds the row and nobody has replaced the request since it was
     * claimed. A replacement stays pending and runs after this call, so the latest request is always the
     * last to reach the provider.
     */
    private void finish(Task task, String status, String error) {
        int finished = jdbc.update("""
                UPDATE identity_task SET status = ?, finished_at = now(), last_error = ?, claim_id = NULL
                WHERE id = ? AND claim_id = ? AND generation = ?
                """, status, error, task.id(), task.claim(), task.generation());
        if (finished == 0) {
            releaseForReplacement(task);
        }
    }

    private void fail(Task task, RuntimeException failure) {
        String error = truncated(failure);
        int attempts = task.attempts();
        if (attempts >= MOST_ATTEMPTS) {
            if (task.kind() == Kind.CHANGE_EMAIL && !gaveUpOnRequest(task, error)) {
                reschedule(task, attempts, error);
                return;
            }
            log.error("Identity task {} {} gave up after {} attempts: {}", task.kind(), task.id(), attempts, error);
            finish(task, "FAILED", error);
            return;
        }
        log.warn("Identity task {} {} failed on attempt {}: {}", task.kind(), task.id(), attempts, error);
        reschedule(task, attempts, error);
    }

    /**
     * Closes the email change request before the task is marked failed, so a crash or an error in between
     * leaves the task pending and the next pass closes it, never a failed task beside an approved request.
     * Skipped when this attempt has lost the row: whoever holds it now owns the outcome.
     *
     * @return false if the request could not be closed and the task should run again
     */
    private boolean gaveUpOnRequest(Task task, String error) {
        Integer held = jdbc.queryForObject("""
                SELECT count(*) FROM identity_task WHERE id = ? AND claim_id = ? AND generation = ?
                """, Integer.class, task.id(), task.claim(), task.generation());
        if (held == null || held == 0) {
            return true;
        }
        try {
            emailChanges.getObject().giveUp(task.emailChange(), error);
            return true;
        } catch (RuntimeException failure) {
            log.warn("Could not close email change {} after its task gave up: {}", task.emailChange(),
                    truncated(failure));
            return false;
        }
    }

    private void reschedule(Task task, int attempts, String error) {
        int rescheduled = jdbc.update("""
                UPDATE identity_task
                SET next_attempt_at = now() + (? * INTERVAL '1 second'), last_error = ?, claim_id = NULL
                WHERE id = ? AND claim_id = ? AND generation = ?
                """, waitAfter(attempts).toSeconds(), error, task.id(), task.claim(), task.generation());
        if (rescheduled == 0) {
            releaseForReplacement(task);
        }
    }

    /**
     * The request was replaced while this attempt held it: lets the replacement, which waited for this
     * call, run now. Does nothing if another attempt has since taken the row.
     */
    private void releaseForReplacement(Task task) {
        log.info("Discarded stale identity task result id={} kind={} generation={}",
                task.id(), task.kind(), task.generation());
        jdbc.update("""
                UPDATE identity_task SET claim_id = NULL, next_attempt_at = now()
                WHERE id = ? AND claim_id = ? AND status = 'PENDING'
                """, task.id(), task.claim());
    }

    static Duration waitAfter(int attempts) {
        Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(attempts - 1, 20));
        return wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
    }

    private static String truncated(RuntimeException failure) {
        String message = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        return message.length() <= ERROR_LENGTH ? message : message.substring(0, ERROR_LENGTH);
    }
}
