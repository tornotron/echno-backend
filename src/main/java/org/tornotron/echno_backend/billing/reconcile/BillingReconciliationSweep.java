package org.tornotron.echno_backend.billing.reconcile;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.BillingGateway;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.webhook.BillingReconciliationService;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.multitenancy.WithoutTenant;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The scheduled half of the reconciliation fallback (spec section 5.4). Webhooks are the
 * source of truth but can be missed, so once an hour this asks the provider about every
 * provider-backed subscription that looks stale and projects the answer, which turns a
 * missed webhook into a delay rather than a permanently wrong entitlement. It then hands
 * the inbox rows still waiting or failed back to the projector, up to its attempt bound.
 *
 * <p>Stale means: a live row (ACTIVE, TRIALING, PAST_DUE) whose period has ended, any row
 * in PAST_DUE at all (the provider is retrying and the outcome may have been missed), and a
 * row left INCOMPLETE longer than the configured wait. Only rows of the configured provider
 * are looked at; MANUAL rows have nothing to reconcile against.
 *
 * <p>Runs per organization through {@link TenantScopedJobRunner}, so every row it touches
 * is checked against the organization it belongs to like any other write, and one
 * organization's failure costs the others nothing. With no provider configured the pass
 * returns at once: the bean exists, the schedule fires, nothing is fetched.
 *
 * <p>A pass takes at most {@code max-per-run} stale rows, and walks the stale set in id order
 * from where the previous pass stopped, wrapping to the start once it reaches the end. Rows
 * that stay stale pass after pass (a renewal the provider keeps failing) therefore cannot
 * refill every pass and starve the rows behind them: with N stale rows and a cap of C, every
 * row that stays stale gets an attempt within ceil(N / C) passes (#1122). The provider's cursor is shared
 * across restarts and replicas. It advances only after the batch has been attempted.
 *
 * <p>{@code @Scheduled} elects no leader; on N replicas the pass runs N times. Each fetch
 * projects the provider's current truth, so a repeated pass changes nothing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "echno.billing.reconcile.enabled", havingValue = "true", matchIfMissing = true)
public class BillingReconciliationSweep {

    private static final List<SubscriptionStatus> LIVE =
            List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.TRIALING, SubscriptionStatus.PAST_DUE);

    private final BillingGateway gateway;
    private final SubscriptionRepository subscriptions;
    private final BillingReconciliationService reconciliation;
    private final TenantScopedJobRunner tenantRunner;
    private final BillingReconcileProperties properties;
    private final ProviderCompensationService compensations;

    private static final long START = Long.MIN_VALUE;

    @Scheduled(cron = "${echno.billing.reconcile.cron:0 0 * * * *}", zone = "${echno.billing.reconcile.zone:UTC}")
    @WithoutTenant("The sweep belongs to no organization; each subscription is reconciled pinned to its own")
    public void sweep() {
        try {
            runPass();
        } catch (Exception e) {
            log.error("Billing reconciliation pass failed: {}", e.getMessage(), e);
        }
    }

    /** What one pass did; package-private so a test can run it without waiting on the cron. */
    record Summary(int organizations, int reconciled, int failed, int retried, int compensated) {
        static final Summary NONE = new Summary(0, 0, 0, 0, 0);
    }

    /**
     * The next at most {@code cap} stale rows in id order after the cursor, wrapping to the
     * lowest id once the end is reached, without advancing the cursor yet. A row is
     * never taken twice in one pass: the wrapped part stops at the id the pass started after.
     */
    private List<Subscription> nextStaleBatch(Instant now, Instant incompleteBefore, Instant canceledAfter, int cap, long after) {
        List<Subscription> batch = new ArrayList<>(fetchAfter(after, now, incompleteBefore, canceledAfter, cap));
        if (batch.size() < cap && after != START) {
            for (Subscription row : fetchAfter(START, now, incompleteBefore, canceledAfter, cap - batch.size())) {
                if (row.getId() > after) {
                    break;
                }
                batch.add(row);
            }
        }
        return batch;
    }

    private List<Subscription> fetchAfter(long afterId, Instant now, Instant incompleteBefore,
                                          Instant canceledAfter, int limit) {
        return subscriptions.findStaleProviderSubscriptionsAfter(gateway.providerId(), LIVE, now,
                incompleteBefore, canceledAfter, afterId, PageRequest.of(0, limit));
    }

    Summary runPass() {
        if (!gateway.isEnabled()) {
            log.debug("Billing reconciliation skipped: no billing provider is configured");
            return Summary.NONE;
        }
        Instant now = Instant.now();
        Instant incompleteBefore = now.minus(Math.max(0, properties.getIncompleteAfterMinutes()), ChronoUnit.MINUTES);
        Instant canceledAfter = now.minus(Math.max(0, properties.getCanceledLookbackDays()), ChronoUnit.DAYS);
        int cap = Math.max(1, properties.getMaxPerRun());
        String provider = gateway.providerId().name();
        long after = subscriptions.reconciliationPosition(provider).orElse(START);
        List<Subscription> stale = nextStaleBatch(now, incompleteBefore, canceledAfter, cap, after);
        long next = stale.isEmpty() ? START : stale.getLast().getId();
        if (stale.size() == cap) {
            log.info("Billing reconciliation took its per-pass cap of {} stale subscription(s); the next pass continues after subscription {}",
                    cap, next);
        }

        Map<Long, List<Subscription>> byOrganization = new LinkedHashMap<>();
        for (Subscription row : stale) {
            byOrganization.computeIfAbsent(row.getOrganizationId(), k -> new ArrayList<>()).add(row);
        }

        int reconciled = 0;
        int failed = 0;
        for (Map.Entry<Long, List<Subscription>> entry : byOrganization.entrySet()) {
            Long organizationId = entry.getKey();
            for (Subscription row : entry.getValue()) {
                try {
                    String outcome = tenantRunner.callForTenant(organizationId,
                            () -> reconciliation.reconcile(row.getExternalSubscriptionId()));
                    log.info("Billing reconciliation repaired subscription {} ({}) of organization {}: {}",
                            row.getId(), row.getExternalSubscriptionId(), organizationId, outcome);
                    reconciled++;
                } catch (Exception e) {
                    log.error("Billing reconciliation could not repair subscription {} ({}) of organization {}: {}",
                            row.getId(), row.getExternalSubscriptionId(), organizationId, e.getMessage(), e);
                    failed++;
                }
            }
        }

        if (next != after) {
            subscriptions.advanceReconciliation(provider, after, next);
        }
        int retried = reconciliation.retryPending(Math.max(1, properties.getRetryBatch()));
        int compensated = compensations.retryDue(Math.max(1, properties.getRetryBatch()));

        Summary summary = new Summary(byOrganization.size(), reconciled, failed, retried, compensated);
        log.info("Billing reconciliation looked at {} stale subscription(s) across {} organization(s): "
                        + "repaired {}, failed {}; re-queued {} inbox row(s); retried {} provider cancellation(s)",
                stale.size(), summary.organizations(), summary.reconciled(), summary.failed(), summary.retried(),
                summary.compensated());
        return summary;
    }
}
