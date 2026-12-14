package org.tornotron.echno_backend.billing.services;

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.tornotron.echno_backend.billing.Feature;
import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.PlanFeature;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.components.SubscriptionCache;
import org.tornotron.echno_backend.billing.components.SubscriptionCacheBroadcaster;
import org.tornotron.echno_backend.billing.dto.BillingMapper;
import org.tornotron.echno_backend.billing.entitlement.PastDueGracePolicy;
import org.tornotron.echno_backend.billing.enums.FeatureType;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.repositories.PlanRepository;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.repositories.UsageRecordRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #1123: two application replicas, each with its own {@link SubscriptionCache} and
 * {@link SubscriptionService}, over one shared database (a repository mock both read). A plan
 * change written on replica A must reach replica B's entitlement decisions:
 *
 * <ul>
 *   <li>at once when the invalidation broadcast is delivered, for an upgrade and a downgrade;</li>
 *   <li>within the cache expiry when the broadcast is lost, for an upgrade and a downgrade;</li>
 *   <li>never before the write's transaction completes, and harmlessly on a rollback;</li>
 *   <li>without a read that was in flight across the write parking the old plan afterwards.</li>
 * </ul>
 *
 * <p>Each replica's expiry is driven by its own fake ticker, so nothing here sleeps.
 */
class SubscriptionCacheReplicaConsistencyTest {

    private static final Long ORG = 77L;
    private static final String CODE = "advanced-reports";
    private static final Duration TTL = SubscriptionCache.DEFAULT_TTL;

    private final SubscriptionRepository database = mock(SubscriptionRepository.class);
    private final AtomicReference<Subscription> committedRow = new AtomicReference<>();

    /** Whether broadcasts reach the peer; false stands in for a lost message or a Redis outage. */
    private final AtomicBoolean delivered = new AtomicBoolean(true);
    private final AtomicInteger broadcasts = new AtomicInteger();

    private Replica a;
    private Replica b;

    /** One replica: its own cache, ticker and service, broadcasting to the other replica. */
    private final class Replica {
        final FakeTicker ticker = new FakeTicker();
        final SubscriptionCache cache;
        final SubscriptionService service;
        Replica peer;

        Replica() {
            cache = new SubscriptionCache(TTL, ticker, () -> new SubscriptionCacheBroadcaster() {
                @Override
                public void evict(Long organizationId) {
                    broadcasts.incrementAndGet();
                    if (delivered.get()) {
                        peer.cache.evict(organizationId);
                    }
                }

                @Override
                public void evictAll() {
                    broadcasts.incrementAndGet();
                    if (delivered.get()) {
                        peer.cache.evictAll();
                    }
                }
            });
            service = new SubscriptionService(database, mock(PlanRepository.class),
                    mock(UsageRecordRepository.class), cache, new PastDueGracePolicy(7));
        }

        boolean allowed() {
            return service.checkFeatureAccess(ORG, CODE).isAllowed();
        }
    }

    private static final class FakeTicker implements Ticker {
        private final AtomicLong nanos = new AtomicLong(1);

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration by) {
            nanos.addAndGet(by.toNanos());
        }
    }

    @BeforeEach
    void twoReplicas() {
        when(database.findActiveSubscription(ORG)).thenAnswer(call -> Optional.ofNullable(committedRow.get()));
        a = new Replica();
        b = new Replica();
        a.peer = b;
        b.peer = a;
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static Subscription onPlan(boolean includesFeature) {
        Feature feature = Feature.builder().id(9L).code(CODE).featureType(FeatureType.BOOLEAN).build();
        Plan plan = includesFeature
                ? Plan.builder().id(2L).code("pro").planFeatures(Set.of(PlanFeature.builder().feature(feature).enabled(true).build())).build()
                : Plan.builder().id(1L).code("basic").planFeatures(Set.of()).build();
        Instant now = Instant.now();
        return Subscription.builder().id(1L).organizationId(ORG).plan(plan)
                .status(SubscriptionStatus.ACTIVE)
                .currentPeriodStart(now.minus(1, ChronoUnit.DAYS))
                .currentPeriodEnd(now.plus(29, ChronoUnit.DAYS))
                .build();
    }

    /** Both replicas have read and cached the organization's subscription. */
    private void warmBoth(boolean includesFeature) {
        committedRow.set(onPlan(includesFeature));
        assertThat(a.allowed()).isEqualTo(includesFeature);
        assertThat(b.allowed()).isEqualTo(includesFeature);
    }

    /**
     * Replica A changes the plan in a transaction and commits, the way SubscriptionService
     * and the webhook projector do: evict on write, then make the row visible, then complete.
     */
    private void commitPlanChangeOnA(boolean includesFeature) {
        inTransaction(() -> a.cache.evictOnWrite(ORG), () -> committedRow.set(onPlan(includesFeature)),
                TransactionSynchronization.STATUS_COMMITTED);
    }

    private void inTransaction(Runnable write, Runnable commit, int outcome) {
        TransactionSynchronizationManager.initSynchronization();
        try {
            write.run();
            commit.run();
            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            for (TransactionSynchronization synchronization : synchronizations) {
                synchronization.afterCompletion(outcome);
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void upgradeOnOneReplica_isGrantedOnThePeerAtOnce_whenTheBroadcastArrives() {
        warmBoth(false);

        commitPlanChangeOnA(true);

        assertThat(b.allowed()).isTrue();
        assertThat(a.allowed()).isTrue();
    }

    @Test
    void downgradeOnOneReplica_isWithdrawnOnThePeerAtOnce_whenTheBroadcastArrives() {
        warmBoth(true);

        commitPlanChangeOnA(false);

        assertThat(b.allowed()).isFalse();
        assertThat(a.allowed()).isFalse();
    }

    @Test
    void downgrade_withTheBroadcastLost_isWithdrawnOnThePeerWithinTheExpiry() {
        warmBoth(true);
        delivered.set(false);

        commitPlanChangeOnA(false);

        assertThat(a.allowed()).as("the writing replica sees its own change at once").isFalse();
        b.ticker.advance(TTL.minusSeconds(1));
        assertThat(b.allowed()).as("inside the expiry the peer may still serve its snapshot").isTrue();
        b.ticker.advance(Duration.ofSeconds(1).plusMillis(1));
        assertThat(b.allowed()).as("past the expiry the peer must have re-read the row").isFalse();
    }

    @Test
    void upgrade_withTheBroadcastLost_isGrantedOnThePeerWithinTheExpiry() {
        warmBoth(false);
        delivered.set(false);

        commitPlanChangeOnA(true);

        b.ticker.advance(TTL.plusMillis(1));
        assertThat(b.allowed()).isTrue();
    }

    @Test
    void theDefaultPropagationBound_isFiveMinutes() {
        assertThat(TTL).isEqualTo(Duration.ofMinutes(5));
        assertThat(new SubscriptionCache().ttl()).isEqualTo(TTL);
        assertThat(new SubscriptionCache(Duration.ofSeconds(5), Ticker.systemTicker(), () -> null).ttl())
                .isEqualTo(Duration.ofSeconds(5));
        assertThat(new SubscriptionCache(Duration.ZERO, Ticker.systemTicker(), () -> null).ttl())
                .as("a zero or negative expiry falls back to the default rather than disabling the bound")
                .isEqualTo(TTL);
    }

    /**
     * The broadcast goes out once the transaction has completed, not at the point of the write:
     * a peer that re-read before the commit would only cache the old row again.
     */
    @Test
    void theBroadcast_waitsForTheTransactionToComplete() {
        warmBoth(false);
        TransactionSynchronizationManager.initSynchronization();
        a.cache.evictOnWrite(ORG);

        assertThat(broadcasts).hasValue(0);
        assertThat(b.cache.get(ORG)).as("the peer is untouched while the write is in flight").isNotNull();

        committedRow.set(onPlan(true));
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }
        TransactionSynchronizationManager.clearSynchronization();

        assertThat(broadcasts).hasValue(1);
        assertThat(b.allowed()).isTrue();
    }

    /** A rolled-back write still clears the peer, which then re-reads the unchanged row. */
    @Test
    void aRolledBackWrite_leavesThePeerOnTheUnchangedPlan() {
        warmBoth(true);

        inTransaction(() -> a.cache.evictOnWrite(ORG), () -> { }, TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(broadcasts).hasValue(1);
        assertThat(b.cache.get(ORG)).isNull();
        assertThat(b.allowed()).isTrue();
        assertThat(a.allowed()).isTrue();
    }

    /** A plan write empties every replica, because every snapshot carries a copy of its plan. */
    @Test
    void aPlanWrite_emptiesThePeerToo() {
        warmBoth(true);

        inTransaction(a.cache::evictAllOnWrite, () -> committedRow.set(onPlan(false)),
                TransactionSynchronization.STATUS_COMMITTED);

        assertThat(b.allowed()).isFalse();
    }

    /**
     * A read on B that loaded the old row while the change was committing, and whose result
     * arrives after the broadcast evicted B's entry, must not park the old plan for a whole
     * expiry. The answer it returns is the old one, which is unavoidable for a read that began
     * first; the next read is not.
     */
    @Test
    void aReadInFlightAcrossTheBroadcast_doesNotCacheTheOldPlan() {
        committedRow.set(onPlan(true));
        Subscription oldRow = committedRow.get();
        AtomicBoolean raced = new AtomicBoolean();
        when(database.findActiveSubscription(ORG)).thenAnswer(call -> {
            if (raced.compareAndSet(false, true)) {
                // B has loaded the old row; meanwhile A commits a downgrade and broadcasts.
                commitPlanChangeOnA(false);
                return Optional.of(oldRow);
            }
            return Optional.ofNullable(committedRow.get());
        });

        assertThat(b.allowed()).isTrue();

        assertThat(b.cache.get(ORG)).as("the old plan was not cached after the eviction").isNull();
        assertThat(b.allowed()).isFalse();
    }

    @Test
    void putWithAStaleEpoch_isDiscarded_andWithACurrentOneIsKept() {
        var snapshot = BillingMapper.toSubscriptionSnapshot(onPlan(true));
        long before = a.cache.epoch();
        a.cache.evict(ORG);
        a.cache.put(ORG, snapshot, before);
        assertThat(a.cache.get(ORG)).isNull();

        a.cache.put(ORG, snapshot, a.cache.epoch());
        assertThat(a.cache.get(ORG)).isEqualTo(snapshot);
    }

    /**
     * The fence is per organization: an eviction for one organization does not make another
     * organization's in-flight read skip the cache, so a burst of webhooks for many
     * organizations does not turn into cache misses for every tenant.
     */
    @Test
    void anEvictionOfAnotherOrganization_doesNotDiscardAPut() {
        var snapshot = BillingMapper.toSubscriptionSnapshot(onPlan(true));
        long before = a.cache.epoch();
        a.cache.evict(ORG + 1);
        a.cache.evictOnWrite(ORG + 2);

        a.cache.put(ORG, snapshot, before);

        assertThat(a.cache.get(ORG)).isEqualTo(snapshot);
    }

    /** Emptying the whole cache fences every organization's in-flight read. */
    @Test
    void anEvictAllSinceTheRead_discardsThePutForEveryOrganization() {
        var snapshot = BillingMapper.toSubscriptionSnapshot(onPlan(true));
        long before = a.cache.epoch();
        a.cache.evictAll();

        a.cache.put(ORG, snapshot, before);
        a.cache.put(ORG + 1, snapshot, before);

        assertThat(a.cache.get(ORG)).isNull();
        assertThat(a.cache.get(ORG + 1)).isNull();
    }

    /**
     * An organization evicted after an evictAll is still fenced: evictAll drops only the
     * per-organization stamps its generation already covers.
     */
    @Test
    void anOrganizationEvictedAfterAnEvictAll_isStillFenced() {
        var snapshot = BillingMapper.toSubscriptionSnapshot(onPlan(true));
        a.cache.evictAll();
        long before = a.cache.epoch();
        a.cache.evict(ORG);
        a.cache.evictAll();
        long afterBoth = a.cache.epoch();
        a.cache.evict(ORG);

        a.cache.put(ORG, snapshot, before);
        assertThat(a.cache.get(ORG)).isNull();
        a.cache.put(ORG, snapshot, afterBoth);
        assertThat(a.cache.get(ORG)).as("the last evict came after this read began").isNull();
        a.cache.put(ORG, snapshot, a.cache.epoch());
        assertThat(a.cache.get(ORG)).isEqualTo(snapshot);
    }

    @Test
    void aFailingBroadcaster_doesNotFailTheWrite() {
        SubscriptionCache cache = new SubscriptionCache(TTL, Ticker.systemTicker(), () -> new SubscriptionCacheBroadcaster() {
            @Override
            public void evict(Long organizationId) {
                throw new IllegalStateException("redis down");
            }

            @Override
            public void evictAll() {
                throw new IllegalStateException("redis down");
            }
        });

        cache.evictOnWrite(ORG);
        cache.evictAllOnWrite();
    }
}
