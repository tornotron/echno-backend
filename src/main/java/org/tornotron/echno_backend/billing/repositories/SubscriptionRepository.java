package org.tornotron.echno_backend.billing.repositories;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.ProviderId;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    /**
     * A TRIALING row no provider backs whose trial has ended by {@code :now}. Kept in step with
     * {@code ManualTrial.hasEnded}, which is the same test on a loaded row.
     */
    String ENDED_MANUAL_TRIAL =
            "s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.TRIALING " +
            "AND s.trialEnd IS NOT NULL AND s.trialEnd <= :now " +
            "AND (s.provider = org.tornotron.echno_backend.billing.gateway.ProviderId.MANUAL " +
            "OR s.externalSubscriptionId IS NULL)";

    /**
     * The organization's subscription that grants access right now: one in an active status
     * whose current period has not ended. The period check is what stops a row that nothing
     * ever transitioned out of TRIALING from reading as live months after it lapsed.
     *
     * <p>A manual trial (no provider behind it) stops counting at its trial end, not its period
     * end; see {@code ManualTrial}. The trial clause mirrors {@code ManualTrial.hasEnded}.
     */
    @Query("SELECT s FROM Subscription s " +
           "LEFT JOIN FETCH s.plan p " +
           "LEFT JOIN FETCH p.planFeatures pf " +
           "LEFT JOIN FETCH pf.feature " +
           "WHERE s.organizationId = :organizationId AND s.status IN :activeStatuses " +
           "AND s.currentPeriodEnd > :now " +
           "AND NOT (" + ENDED_MANUAL_TRIAL + ")")
    Optional<Subscription> findActiveSubscription(
            @Param("organizationId") Long organizationId,
            @Param("activeStatuses") List<SubscriptionStatus> activeStatuses,
            @Param("now") Instant now
            );

    default Optional<Subscription> findActiveSubscription(Long organizationId) {
        return findActiveSubscription(organizationId,
                Arrays.asList(SubscriptionStatus.ACTIVE, SubscriptionStatus.TRIALING),
                Instant.now());
    }

    /** Record failed attempts too. A slower overlapping pass cannot move the timestamp backwards. */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE subscription SET last_reconcile_attempt_at = :attemptedAt
            WHERE provider = :provider AND id IN (:ids)
              AND (last_reconcile_attempt_at IS NULL OR last_reconcile_attempt_at < :attemptedAt)
            """, nativeQuery = true)
    int recordAttempts(@Param("provider") String provider, @Param("ids") List<Long> ids,
                       @Param("attemptedAt") Instant attemptedAt);

    /**
     * Never-attempted rows first, then the oldest pass. Within the same pass the
     * rows that need repair come first: a failed renewal, then a live row whose period lapsed,
     * then a recent cancellation to confirm, and only then abandoned checkouts. Abandoned
     * checkouts used to sort first by period end and, past a few dozen, filled the per-pass cap
     * ahead of everything else. A superseded row is never re-read: the gateway row that
     * replaced it is the live one by definition.
     */
    @Query("SELECT s FROM Subscription s LEFT JOIN FETCH s.plan " +
           "WHERE s.provider = :provider AND s.externalSubscriptionId IS NOT NULL AND (" +
           "(s.status IN :liveStatuses AND s.currentPeriodEnd < :now) " +
           "OR s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.PAST_DUE " +
           "OR (s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.INCOMPLETE " +
           "AND s.createdAt < :incompleteBefore) " +
           "OR (s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.CANCELED " +
           "AND s.canceledAt > :canceledAfter " +
           "AND (s.cancellationReason IS NULL OR s.cancellationReason NOT LIKE 'Superseded by%'))) " +
           "ORDER BY s.lastReconcileAttemptAt ASC NULLS FIRST, CASE " +
           "WHEN s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.PAST_DUE THEN 0 " +
           "WHEN s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.INCOMPLETE THEN 3 " +
           "WHEN s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.CANCELED THEN 2 " +
           "ELSE 1 END ASC, s.currentPeriodEnd ASC, s.id ASC")
    List<Subscription> findStaleProviderSubscriptions(
            @Param("provider") ProviderId provider,
            @Param("liveStatuses") List<SubscriptionStatus> liveStatuses,
            @Param("now") Instant now,
            @Param("incompleteBefore") Instant incompleteBefore,
            @Param("canceledAfter") Instant canceledAfter,
            Pageable pageable);

    /**
     * The organization's past-due subscriptions, the most recently paid-up first. Whether one
     * still grants access is the grace policy's call, made in the service against the clock.
     */
    @Query("SELECT s FROM Subscription s " +
           "LEFT JOIN FETCH s.plan p " +
           "LEFT JOIN FETCH p.planFeatures pf " +
           "LEFT JOIN FETCH pf.feature " +
           "WHERE s.organizationId = :organizationId AND s.status = :status " +
           "ORDER BY s.currentPeriodEnd DESC")
    List<Subscription> findByOrganizationIdAndStatusOrderByCurrentPeriodEndDesc(
            @Param("organizationId") Long organizationId,
            @Param("status") SubscriptionStatus status);

    /**
     * Whether the organization has already been given its plan trial: some row of its own
     * carries a trial start, or a provider subscription of its own went past the checkout
     * (any status other than INCOMPLETE / INCOMPLETE_EXPIRED). A plan's trial is granted on
     * the first subscription only, so a checkout after either gets no trial. The row of the
     * checkout being decided is left out by its provider id; pass an empty string when there
     * is none yet. An abandoned checkout (a row still INCOMPLETE) never counts.
     */
    @Query("SELECT COUNT(s) > 0 FROM Subscription s WHERE s.organizationId = :organizationId "
           + "AND (s.externalSubscriptionId IS NULL OR s.externalSubscriptionId <> :excludeExternalId) "
           + "AND (s.trialStart IS NOT NULL OR (s.provider <> :manual AND s.status NOT IN :unstarted))")
    boolean existsEarlierTrialOrProviderSubscription(@Param("organizationId") Long organizationId,
                                                     @Param("excludeExternalId") String excludeExternalId,
                                                     @Param("manual") ProviderId manual,
                                                     @Param("unstarted") List<SubscriptionStatus> unstarted);

    /** Whether a checkout on a trial plan still earns the trial; see {@link #existsEarlierTrialOrProviderSubscription}. */
    default boolean trialAlreadyUsed(Long organizationId, String excludeExternalId) {
        return existsEarlierTrialOrProviderSubscription(organizationId, excludeExternalId == null ? "" : excludeExternalId,
                ProviderId.MANUAL, List.of(SubscriptionStatus.INCOMPLETE, SubscriptionStatus.INCOMPLETE_EXPIRED));
    }

    default List<Subscription> findPastDueSubscriptions(Long organizationId) {
        return findByOrganizationIdAndStatusOrderByCurrentPeriodEndDesc(organizationId, SubscriptionStatus.PAST_DUE);
    }

    /**
     * Every manual trial that has ended and is still TRIALING, across organizations, oldest
     * trial end first; what {@code ManualTrialExpirySweep} moves to the Free plan. The cap is
     * the page size.
     */
    @Query("SELECT s FROM Subscription s WHERE " + ENDED_MANUAL_TRIAL + " ORDER BY s.trialEnd ASC")
    List<Subscription> findEndedManualTrials(@Param("now") Instant now, Pageable pageable);

    /**
     * The organization's manual trials that have ended but not yet been moved off TRIALING,
     * newest trial end first. Between the trial end and the sweep's next pass, this is what
     * tells the gate to answer from the Free plan.
     */
    @Query("SELECT s FROM Subscription s WHERE s.organizationId = :organizationId AND "
           + ENDED_MANUAL_TRIAL + " ORDER BY s.trialEnd DESC")
    List<Subscription> findEndedManualTrials(@Param("organizationId") Long organizationId, @Param("now") Instant now);

    @Query("SELECT s FROM Subscription s WHERE s.currentPeriodEnd < :now " +
           "AND s.status IN ('ACTIVE', 'TRIALING', 'PAST_DUE')")
    List<Subscription> findExpiredSubscriptions(@Param("now")Instant now);

    List<Subscription> findByOrganizationIdOrderByCreatedAtDescIdDesc(Long organizationId);

    /** The projection row a provider subscription id maps to, with its plan graph, for the webhook projector. */
    @Query("SELECT s FROM Subscription s " +
           "LEFT JOIN FETCH s.plan p " +
           "LEFT JOIN FETCH p.planFeatures pf " +
           "LEFT JOIN FETCH pf.feature " +
           "WHERE s.provider = :provider AND s.externalSubscriptionId = :externalSubscriptionId")
    Optional<Subscription> findByProviderAndExternalSubscriptionId(
            @Param("provider") ProviderId provider,
            @Param("externalSubscriptionId") String externalSubscriptionId);

    /** Every row of the organization in one of the given statuses; what a gateway activation supersedes. */
    List<Subscription> findByOrganizationIdAndStatusIn(Long organizationId, List<SubscriptionStatus> statuses);
}
