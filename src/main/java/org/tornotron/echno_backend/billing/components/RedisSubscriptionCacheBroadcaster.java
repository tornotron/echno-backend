package org.tornotron.echno_backend.billing.components;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Broadcasts {@link SubscriptionCache} evictions over Redis pub/sub when
 * {@code echno.cache.provider=redis}, so a plan change on one replica normally reaches the
 * others within milliseconds instead of at the cache expiry (#1123).
 *
 * <p>Messages are {@code <origin>|org|<organizationId>} or {@code <origin>|all}. The origin is
 * a per-process id, so a replica ignores its own messages because it has already evicted locally.
 *
 * <p>Publishing goes through the {@code stringRedisTemplate} bean that
 * {@code ChatRealtimeRedisConfig} declares on the shared connection factory under the same
 * condition, rather than a second template built here.
 *
 * <p>The listener container is created here instead of being declared as a bean. A second
 * {@link RedisMessageListenerContainer} bean would make the chat module's injection by type
 * ambiguous. Like chat, it does not start with the context, because an unreachable Redis must
 * not stop the API from booting. {@link #ensureSubscribed()} starts it after startup and keeps
 * retrying. Until it is subscribed, and whenever a publish fails, the cache expiry still bounds
 * how stale a peer can be.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "echno.cache.provider", havingValue = "redis")
public class RedisSubscriptionCacheBroadcaster implements SubscriptionCacheBroadcaster, MessageListener {

    public static final String CHANNEL = "echno:billing:subscription-cache";

    private static final long RECOVERY_INTERVAL_MS = 10_000L;

    private final SubscriptionCache cache;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer container;
    private final String origin = UUID.randomUUID().toString();
    private final AtomicBoolean reportedFailure = new AtomicBoolean();

    public RedisSubscriptionCacheBroadcaster(RedisConnectionFactory connectionFactory,
                                             StringRedisTemplate stringRedisTemplate,
                                             SubscriptionCache cache) {
        this.cache = cache;
        this.redis = stringRedisTemplate;
        this.container = new RedisMessageListenerContainer();
        this.container.setConnectionFactory(connectionFactory);
        this.container.addMessageListener(this, new ChannelTopic(CHANNEL));
        this.container.setRecoveryBackoff(new FixedBackOff(RECOVERY_INTERVAL_MS, Long.MAX_VALUE));
        this.container.afterPropertiesSet();
    }

    @Override
    public void evict(Long organizationId) {
        redis.convertAndSend(CHANNEL, origin + "|org|" + organizationId);
    }

    @Override
    public void evictAll() {
        redis.convertAndSend(CHANNEL, origin + "|all");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        apply(new String(message.getBody(), StandardCharsets.UTF_8));
    }

    /** Applies one received message to this replica's cache; package-private for tests. */
    void apply(String body) {
        String[] parts = body.split("\\|", 3);
        if (parts.length < 2 || origin.equals(parts[0])) {
            return;
        }
        if ("all".equals(parts[1])) {
            cache.evictAll();
        } else if ("org".equals(parts[1]) && parts.length == 3) {
            try {
                cache.evict(Long.valueOf(parts[2]));
            } catch (NumberFormatException e) {
                // A message naming no organization cannot be applied narrowly, so be safe.
                cache.evictAll();
            }
        } else {
            cache.evictAll();
        }
    }

    @Scheduled(initialDelay = 0, fixedDelay = 30_000L)
    public void ensureSubscribed() {
        if (container.isRunning()) {
            return;
        }
        try {
            container.start();
            log.info("Subscription cache invalidation subscribed to Redis channel {}", CHANNEL);
            reportedFailure.set(false);
        } catch (Exception e) {
            if (reportedFailure.compareAndSet(false, true)) {
                log.error("Subscription cache invalidation could not subscribe to Redis ({}). Peers "
                        + "converge within the cache expiry of {} until Redis is reachable.", e.getMessage(), cache.ttl());
            }
        }
    }

    @PreDestroy
    void shutdown() throws Exception {
        container.destroy();
    }
}
