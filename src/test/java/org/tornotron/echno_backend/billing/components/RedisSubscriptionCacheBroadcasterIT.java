package org.tornotron.echno_backend.billing.components;

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.snapshot.PlanSnapshot;
import org.tornotron.echno_backend.billing.snapshot.SubscriptionSnapshot;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #1123 against a real Redis: two {@link RedisSubscriptionCacheBroadcaster}s, each with its own
 * {@link SubscriptionCache} as two replicas would have, sharing one connection factory and one
 * {@code StringRedisTemplate} as the application context wires them. An eviction published by
 * one must reach the other's cache over pub/sub, and must not come back to the publisher.
 *
 * <p>The unit test {@code RedisSubscriptionCacheBroadcasterTest} covers how a message is
 * parsed; this one covers that a message actually crosses Redis, which no mock can show.
 */
@Testcontainers
class RedisSubscriptionCacheBroadcasterIT {

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    private static final Duration DELIVERY = Duration.ofSeconds(10);
    private static final Long ORG = 27L;
    private static final Long OTHER_ORG = 28L;

    private LettuceConnectionFactory connectionFactory;
    private SubscriptionCache cacheA;
    private SubscriptionCache cacheB;
    private RedisSubscriptionCacheBroadcaster replicaA;
    private RedisSubscriptionCacheBroadcaster replicaB;

    @BeforeEach
    void twoReplicasOnOneRedis() {
        connectionFactory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        connectionFactory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(connectionFactory);

        cacheA = new SubscriptionCache(SubscriptionCache.DEFAULT_TTL, Ticker.systemTicker(), () -> replicaA);
        cacheB = new SubscriptionCache(SubscriptionCache.DEFAULT_TTL, Ticker.systemTicker(), () -> replicaB);
        replicaA = new RedisSubscriptionCacheBroadcaster(connectionFactory, template, cacheA);
        replicaB = new RedisSubscriptionCacheBroadcaster(connectionFactory, template, cacheB);

        replicaA.ensureSubscribed();
        replicaB.ensureSubscribed();
        awaitTrue("both replicas subscribed", () -> listening(replicaA) && listening(replicaB));
    }

    @AfterEach
    void close() throws Exception {
        replicaA.shutdown();
        replicaB.shutdown();
        connectionFactory.destroy();
    }

    @Test
    void anOrganizationEvictionPublishedByOneReplica_reachesTheOthersCache() {
        seed(cacheA, ORG);
        seed(cacheB, ORG);
        seed(cacheB, OTHER_ORG);

        replicaA.evict(ORG);

        awaitTrue("replica B drops the evicted organization", () -> cacheB.get(ORG) == null);
        assertThat(cacheB.get(OTHER_ORG)).as("other organizations stay cached on B").isNotNull();
        assertThat(cacheA.get(ORG)).as("the publisher ignores its own message").isNotNull();
    }

    @Test
    void aPlanWideEvictionPublishedByOneReplica_emptiesTheOthersCache() {
        seed(cacheA, ORG);
        seed(cacheB, ORG);
        seed(cacheB, OTHER_ORG);

        replicaA.evictAll();

        awaitTrue("replica B empties its cache", () -> cacheB.get(ORG) == null && cacheB.get(OTHER_ORG) == null);
        assertThat(cacheA.get(ORG)).as("the publisher ignores its own message").isNotNull();
    }

    /** The full path a write takes: evictOnWrite with no transaction evicts locally and announces. */
    @Test
    void aWriteOnOneReplica_evictsBothReplicas() {
        seed(cacheA, ORG);
        seed(cacheB, ORG);

        cacheA.evictOnWrite(ORG);

        assertThat(cacheA.get(ORG)).isNull();
        awaitTrue("replica B drops the entry the write invalidated", () -> cacheB.get(ORG) == null);
    }

    private static void seed(SubscriptionCache cache, Long organizationId) {
        cache.put(organizationId, snapshot(organizationId), cache.epoch());
        assertThat(cache.get(organizationId)).isNotNull();
    }

    private static SubscriptionSnapshot snapshot(Long organizationId) {
        return new SubscriptionSnapshot(
                101L, 12L, organizationId, SubscriptionStatus.ACTIVE,
                Instant.parse("2026-08-01T00:00:00Z"),
                Instant.parse("2099-09-01T00:00:00Z"),
                null, null,
                false, null, null, Instant.parse("2026-01-15T09:30:00Z"), null,
                new PlanSnapshot(3L, "professional-monthly", "Professional", "For growing teams", 4,
                        new BigDecimal("4999.00"), new BigDecimal("49990.00"), "INR",
                        true, true, 14, 25, 2, List.of()));
    }

    private static boolean listening(RedisSubscriptionCacheBroadcaster broadcaster) {
        RedisMessageListenerContainer container =
                (RedisMessageListenerContainer) ReflectionTestUtils.getField(broadcaster, "container");
        return container != null && container.isRunning() && container.isListening();
    }

    private static void awaitTrue(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + DELIVERY.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out after " + DELIVERY + " waiting for: " + what);
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for: " + what, e);
            }
        }
    }
}
