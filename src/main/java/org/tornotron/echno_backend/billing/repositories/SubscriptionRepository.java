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
    @Query(value = "SELECT last_id FROM billing_reconciliation_cursor WHERE provider = :provider", nativeQuery = true)
    Optional<Long> reconciliationPosition(@Param("provider") String provider);

    /** A slow replica must not rewind a pass already completed by another replica. */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO billing_reconciliation_cursor (provider, last_id) VALUES (:provider, :nextId)
            ON CONFLICT (provider) DO UPDATE SET last_id = excluded.last_id
            WHERE billing_reconciliation_cursor.last_id = :previousId
            """, nativeQuery = true)
    int advanceReconciliation(@Param("provider") String provider, @Param("previousId") long previousId,
                              @Param("nextId") long nextId);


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

    /**
     * Provider-backed rows the reconciliation sweep re-reads from the provider: a live row whose
     * period has ended, any PAST_DUE row, a row left INCOMPLETE since before the given cut-off,
     * and a recent cancellation to confirm. A superseded row is never re-read: the gateway row
     * that replaced it is the live one by definition.
     *
     * <p>Keyset-paged by id: only rows with an id above {@code afterId}, ascending, the page
     * size being the cap. The sweep keeps the last id it attempted and wraps to the start once
     * it reaches the end, so every stale row gets a turn within a bounded number of passes. An
     * earlier version always took the first page in a fixed priority order, and rows that stay
     * stale (a renewal the provider keeps failing) refilled that page on every pass and starved
     * everything behind them (#1122).
     */
    @Query("SELECT s FROM Subscription s LEFT JOIN FETCH s.plan " +
           "WHERE s.provider = :provider AND s.externalSubscriptionId IS NOT NULL AND s.id > :afterId AND (" +
           "(s.status IN :liveStatuses AND s.currentPeriodEnd < :now) " +
           "OR s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.PAST_DUE " +
           "OR (s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.INCOMPLETE " +
           "AND s.createdAt < :incompleteBefore) " +
           "OR (s.status = org.tornotron.echno_backend.billing.enums.SubscriptionStatus.CANCELED " +
           "AND s.canceledAt > :canceledAfter " +
           "AND (s.cancellationReason IS NULL OR s.cancellationReason NOT LIKE 'Superseded by%'))) " +
           "ORDER BY s.id ASC")
    List<Subscription> findStaleProviderSubscriptionsAfter(
            @Param("provider") ProviderId provider,
            @Param("liveStatuses") List<SubscriptionStatus> liveStatuses,
            @Param("now") Instant now,
            @Param("incompleteBefore") Instant incompleteBefore,
            @Param("canceledAfter") Instant canceledAfter,
            @Param("afterId") Long afterId,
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

    List<Subscription> findByOrganizationIdOrderByCreatedAtDesc(Long organizationId);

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
