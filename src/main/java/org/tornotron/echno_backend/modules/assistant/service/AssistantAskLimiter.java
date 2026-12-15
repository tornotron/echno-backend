package org.tornotron.echno_backend.modules.assistant.service;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.exception.TooManyAttemptsException;
import org.tornotron.echno_backend.common.ratelimit.AttemptBuckets;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;

/**
 * Per-user request rate limit for assistant {@code ask} calls, backed by {@link AttemptBuckets} so
 * allowances are shared across replicas when {@code echno.cache.provider=redis}.
 *
 * <p>Unlike {@code InviteCodeRedemptionLimiter}, an allowed question is never refunded on success
 * because every completed ask spends model tokens and provider reads.
 */
@Slf4j
@Component
@AssistantModuleEnabled
public class AssistantAskLimiter {

    private static final String USER_KEY_PREFIX = "assistant-ask:user:";
    private static final String FALLBACK_CALLER = "unauthenticated";

    private final AttemptBuckets buckets;
    private final AssistantProperties props;

    public AssistantAskLimiter(AttemptBuckets buckets, AssistantProperties props) {
        this.buckets = buckets;
        this.props = props;
    }

    /**
     * Charges one {@code ask} call against the caller's rolling allowance.
     *
     * @param userId internal user id resolved for the authenticated caller
     * @throws TooManyAttemptsException when the caller has exhausted their window allowance
     */
    public void chargeAsk(Long userId) {
        int capacity = props.getLimits().getAsksPerUser();
        Duration window = props.getLimits().getUserWindow();
        if (capacity <= 0 || window == null || window.isZero() || window.isNegative()) {
            return;
        }
        String key = USER_KEY_PREFIX + callerKey(userId);
        BucketConfiguration configuration = BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(capacity, window))
                .build();
        ConsumptionProbe probe;
        try {
            probe = buckets.bucketFor(key, configuration).tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            // Leave availability intact if the shared bucket store is temporarily unreachable.
            log.error("Assistant rate-limit bucket {} could not be read; ask proceeds unlimited: {}",
                    key, e.getMessage(), e);
            return;
        }
        if (!probe.isConsumed()) {
            log.warn("Assistant ask refused: per-user rate limit reached for {}", key);
            Duration retryAfter = Duration.ofNanos(probe.getNanosToWaitForRefill());
            throw new TooManyAttemptsException("Too many assistant questions. Try again later.", retryAfter);
        }
    }

    private String callerKey(Long userId) {
        if (userId != null) {
            return "id:" + userId;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return FALLBACK_CALLER;
        }
        return "sub:" + authentication.getName();
    }
}
