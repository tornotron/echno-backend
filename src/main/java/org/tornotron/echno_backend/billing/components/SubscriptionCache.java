package org.tornotron.echno_backend.billing.components;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.tornotron.echno_backend.billing.snapshot.SubscriptionSnapshot;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Per-organization cache of the active subscription, so the entitlement check on an annotated endpoint
 * does not query the subscription and its plan graph on every request.
 *
 * <p>What it holds is a {@link SubscriptionSnapshot}: an immutable copy of the row and its
 * plan, taken while the loading transaction is still open. It deliberately holds neither of
 * the two obvious alternatives.
 *
 * <p>Not the {@code Subscription} entity, which is what it used to hold. An entity in a cache
 * is detached by definition and outlives the persistence context that produced it, so anything
 * left uninitialized on it throws {@code LazyInitializationException} on a later hit, in a
 * transaction that cannot reattach it. That was survivable only as long as the loading query
 * kept fetch-joining the whole graph, which no signature enforced. It is also a mutable object
 * shared by every concurrent reader of that organization, so any write path that touched it published a
 * half-finished change to all of them at once.
 *
 * <p>Not {@code SubscriptionDto} either, which is the tempting fix. Two of its entitlement
 * flags, {@code expired} and {@code inTrial}, are comparisons against the current instant, so
 * caching them freezes them for the life of the entry and a subscription that lapses inside
 * that window keeps reporting itself unexpired. The snapshot keeps the timestamps those flags
 * are derived from and leaves the derivation to read time.
 *
 * <h2>Freshness across replicas (#1123)</h2>
 *
 * <p>The cache is in process, one per replica. Every write that changes an organization's
 * subscription evicts that organization's entry, and every write that changes a plan evicts all
 * of them, because a snapshot carries a copy of the plan it was taken against. Those evictions
 * act on this replica at once, and on the others in two ways:
 *
 * <ul>
 *   <li><b>The guarantee: the expiry.</b> An entry lives at most
 *       {@code echno.billing.subscription-cache.ttl} (default five minutes) after it was written,
 *       on every replica, whatever else happens. So a plan change, upgrade or downgrade, a
 *       cancellation or a lapse is visible on every replica within that delay plus the length
 *       of one read that was already in flight when the write committed. This is the allowed
 *       propagation delay, and it holds through a lost or never-sent invalidation.</li>
 *   <li><b>The accelerator: a broadcast.</b> When a {@link SubscriptionCacheBroadcaster} bean
 *       exists ({@code echno.cache.provider=redis}), every eviction is also announced to the
 *       other replicas once the write's transaction has completed, so they normally drop the
 *       entry within milliseconds. The broadcast is best effort; the expiry stays the bound.</li>
 * </ul>
 *
 * <p>The five-minute default suits a single replica, which is how every Compose deployment
 * runs: there the local eviction is the whole story and the expiry never decides freshness, so
 * a shorter one would only multiply {@code findActiveSubscription} reads on every entitled
 * endpoint. A deployment with more than one replica (the k8s staging) shortens it, to 30
 * seconds, through {@code ECHNO_BILLING_SUBSCRIPTION_CACHE_TTL} in its Helm values.
 *
 * <h2>The eviction fence</h2>
 *
 * <p>Eviction is also recorded so that {@link #put(Long, SubscriptionSnapshot, long)} can tell
 * whether a read that loaded the row before an eviction is about to park what it loaded after
 * it. The record is per organization: one sequence hands out a stamp to every eviction, each
 * organization keeps the stamp of its latest eviction, and {@link #evictAll()} raises a
 * generation that covers every organization at once. A reader takes the current stamp before
 * it queries, and its put is refused only when its own organization was evicted, or the whole
 * cache emptied, after that stamp. An eviction for one organization therefore costs other
 * organizations' in-flight reads nothing, which matters when a webhook burst or a
 * reconciliation pass touches many organizations in a row.
 */
@Component
@Slf4j
public class SubscriptionCache {

    /** The propagation bound when none is configured. */
    public static final Duration DEFAULT_TTL = Duration.ofMinutes(5);

    private final Cache<@NonNull Long, SubscriptionSnapshot> cache;
    private final Duration ttl;
    private final Supplier<SubscriptionCacheBroadcaster> broadcaster;

    /** Hands out a stamp to every eviction, local or broadcast; see {@link #put(Long, SubscriptionSnapshot, long)}. */
    private final AtomicLong sequence = new AtomicLong();

    /** The stamp of the latest {@link #evictAll()}; every organization counts as evicted at it. */
    private final AtomicLong generation = new AtomicLong();

    /**
     * The stamp of each organization's latest eviction. One {@code Long} per organization that
     * was ever evicted, so it is bounded by the number of organizations; {@link #evictAll()}
     * drops the entries its generation already covers.
     */
    private final Map<Long, Long> evictedAt = new ConcurrentHashMap<>();

    @Autowired
    public SubscriptionCache(@Value("${echno.billing.subscription-cache.ttl:5m}") Duration ttl,
                             ObjectProvider<SubscriptionCacheBroadcaster> broadcasters) {
        // Looked up lazily: the Redis broadcaster depends on this cache to apply what it receives.
        this(ttl, Ticker.systemTicker(), broadcasters::getIfAvailable);
    }

    /** With the default expiry, the system clock and no broadcast. */
    public SubscriptionCache() {
        this(DEFAULT_TTL, Ticker.systemTicker(), () -> null);
    }

    /** For tests that drive the expiry with their own ticker or stand in for the broadcast. */
    public SubscriptionCache(Duration ttl, Ticker ticker, Supplier<SubscriptionCacheBroadcaster> broadcaster) {
        this.ttl = ttl == null || ttl.isNegative() || ttl.isZero() ? DEFAULT_TTL : ttl;
        this.broadcaster = broadcaster;
        this.cache = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(this.ttl)
                .ticker(ticker)
                .recordStats()
                .build();
    }

    /** How long an entry may outlive the write that made it stale on another replica. */
    public Duration ttl() {
        return ttl;
    }

    public SubscriptionSnapshot get(Long organizationId) {
        return cache.getIfPresent(organizationId);
    }

    /**
     * The current eviction stamp. A reader takes it before it queries the database and hands
     * it to {@link #put(Long, SubscriptionSnapshot, long)}, which compares it with the stamp
     * of the latest eviction of the reader's own organization only.
     */
    public long epoch() {
        return sequence.get();
    }

    /**
     * Caches what a reader loaded, unless this organization was evicted, or the whole cache
     * emptied, since the reader took {@code epochAtRead}: then what it loaded may predate the
     * write that evicted, and caching it would undo that eviction for a whole expiry. Evictions
     * of other organizations do not count. The entry is written first and checked after, and
     * evictions record their stamp before they invalidate, so whichever way the two interleave
     * the stale entry does not survive.
     */
    public void put(Long organizationId, SubscriptionSnapshot subscription, long epochAtRead) {
        cache.put(organizationId, subscription);
        if (evictedSince(organizationId, epochAtRead)) {
            cache.invalidate(organizationId);
        }
    }

    private boolean evictedSince(Long organizationId, long epochAtRead) {
        if (generation.get() > epochAtRead) {
            return true;
        }
        Long lastEviction = evictedAt.get(organizationId);
        return lastEviction != null && lastEviction > epochAtRead;
    }

    /** Drops this replica's entry for the organization; announces nothing. */
    public void evict(Long organizationId) {
        long stamp = sequence.incrementAndGet();
        evictedAt.merge(organizationId, stamp, Long::max);
        cache.invalidate(organizationId);
    }

    /**
     * Evicts an organization's entry for a write that is still in flight, both now and once the
     * surrounding transaction has finished.
     *
     * <p>Evicting only at the point of the write leaves a window: the entry is gone but the
     * change is not committed yet, so a concurrent read misses the cache, re-reads the
     * pre-change row and caches it for the rest of the expiry. An organization that had just changed
     * plan would keep the old entitlement until the entry expired. The second eviction runs on
     * completion rather than on commit, so a rolled-back write clears anything a concurrent
     * read parked in the cache as well.
     *
     * <p>The completion step also announces the eviction to the other replicas (see the class
     * comment), after the transaction rather than before it so a peer that reloads at once
     * reads the committed row. With no transaction active both happen at once.
     *
     * @param organizationId The ID of the organization whose entry the in-flight write invalidates.
     */
    public void evictOnWrite(Long organizationId) {
        evict(organizationId);
        againOnCompletion(() -> {
            evict(organizationId);
            announce(b -> b.evict(organizationId));
        });
    }

    /**
     * Empties the cache for a write that is still in flight, both now and once the surrounding
     * transaction has finished, on the same reasoning as {@link #evictOnWrite(Long)}.
     *
     * <p>The blunt instrument is for plan writes. A snapshot carries a copy of the plan it was
     * taken against, so changing a plan changes what every subscriber of that plan is entitled
     * to, and the entries to invalidate are not addressable by organization without a query. Plan
     * writes are rare administrative operations, so emptying the cache costs a re-read per
     * active organization rather than anything ongoing.
     */
    public void evictAllOnWrite() {
        evictAll();
        againOnCompletion(() -> {
            evictAll();
            announce(SubscriptionCacheBroadcaster::evictAll);
        });
    }

    /** Empties this replica's cache; announces nothing. */
    public void evictAll() {
        long stamp = sequence.incrementAndGet();
        generation.accumulateAndGet(stamp, Long::max);
        // The generation now fences every organization up to this stamp, so the per-organization
        // stamps at or below it say nothing more. One taken by a concurrent evict after this
        // stamp is higher and is kept; ConcurrentHashMap removes each entry conditionally.
        evictedAt.values().removeIf(evicted -> evicted <= stamp);
        cache.invalidateAll();
    }

    /**
     * Tells the other replicas, if a broadcaster exists. Failure is logged and swallowed: the
     * write has already happened, and the expiry still bounds how long a peer can lag.
     */
    private void announce(Consumer<SubscriptionCacheBroadcaster> message) {
        SubscriptionCacheBroadcaster target;
        try {
            target = broadcaster.get();
        } catch (Exception e) {
            log.warn("Subscription cache broadcaster unavailable ({}); peers converge within {}", e.getMessage(), ttl);
            return;
        }
        if (target == null) {
            return;
        }
        try {
            message.accept(target);
        } catch (Exception e) {
            log.warn("Subscription cache invalidation broadcast failed ({}); peers converge within {}", e.getMessage(), ttl);
        }
    }

    /**
     * Runs the eviction again once the surrounding transaction has finished, or right away
     * when there is none (the write is then already visible).
     */
    private void againOnCompletion(Runnable eviction) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            eviction.run();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                eviction.run();
            }
        });
    }

    @Scheduled(fixedRate = 60000)
    public void logStats() {
        CacheStats stats = cache.stats();
        log.debug("Subscription cache stats - Hit rate: {}, Evictions: {}",
                stats.hitRate(), stats.evictionCount());
    }
}
