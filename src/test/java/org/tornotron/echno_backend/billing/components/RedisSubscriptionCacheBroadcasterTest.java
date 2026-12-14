package org.tornotron.echno_backend.billing.components;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * How a replica applies an invalidation it receives over Redis (#1123): an organization
 * message evicts only that organization, a plan-wide message empties the cache, the
 * replica's own messages are ignored because it already evicted locally, and a message it
 * cannot parse empties the cache rather than leaving a possibly stale entry behind. Applying
 * a message never broadcasts again.
 */
class RedisSubscriptionCacheBroadcasterTest {

    private final SubscriptionCache cache = mock(SubscriptionCache.class);
    private final RedisSubscriptionCacheBroadcaster broadcaster =
            new RedisSubscriptionCacheBroadcaster(mock(RedisConnectionFactory.class),
                    mock(StringRedisTemplate.class), cache);

    @Test
    void aPeersOrganizationMessage_evictsThatOrganizationLocally() {
        broadcaster.apply("peer-replica|org|42");

        verify(cache).evict(42L);
        verify(cache, never()).evictAll();
        verify(cache, never()).evictOnWrite(42L);
    }

    @Test
    void aPeersPlanWideMessage_emptiesTheCacheLocally() {
        broadcaster.apply("peer-replica|all");

        verify(cache).evictAll();
        verify(cache, never()).evictAllOnWrite();
    }

    @Test
    void anUnreadableOrganization_emptiesTheCache() {
        broadcaster.apply("peer-replica|org|not-a-number");

        verify(cache).evictAll();
    }

    @Test
    void anUnknownKind_emptiesTheCache() {
        broadcaster.apply("peer-replica|something-new|1");

        verify(cache).evictAll();
    }

    @Test
    void aMessageWithNoKind_isIgnored() {
        broadcaster.apply("garbage");

        verifyNoInteractions(cache);
    }
}
