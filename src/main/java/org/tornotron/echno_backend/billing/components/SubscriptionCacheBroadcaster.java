package org.tornotron.echno_backend.billing.components;

/**
 * Carries {@link SubscriptionCache} evictions to the other replicas. {@link SubscriptionCache}
 * calls it once a write's transaction has completed. A receiving replica applies the message
 * with the local-only {@link SubscriptionCache#evict(Long)} or {@link SubscriptionCache#evictAll()},
 * which do not announce again.
 *
 * <p>Delivery is best effort. A lost message costs at most the cache expiry, which is the
 * guaranteed propagation bound.
 */
public interface SubscriptionCacheBroadcaster {

    void evict(Long organizationId);

    void evictAll();
}
