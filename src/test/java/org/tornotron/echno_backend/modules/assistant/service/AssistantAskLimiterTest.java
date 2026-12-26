package org.tornotron.echno_backend.modules.assistant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.common.exception.TooManyAttemptsException;
import org.tornotron.echno_backend.common.ratelimit.AttemptBuckets;
import org.tornotron.echno_backend.common.ratelimit.InProcessAttemptBuckets;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;

/**
 * Verifies the per-user {@code ask} rate limit against real in-process buckets rather than a mock,
 * matching the repository's {@code AttemptBuckets} contract.
 */
class AssistantAskLimiterTest {

    private AttemptBuckets buckets;
    private AssistantProperties props;

    @BeforeEach
    void setUp() {
        buckets = new InProcessAttemptBuckets();
        props = new AssistantProperties();
        props.getLimits().setAsksPerUser(3);
        props.getLimits().setUserWindow(Duration.ofMinutes(15));
    }

    private AssistantAskLimiter limiter() {
        return new AssistantAskLimiter(buckets, props);
    }

    @Test
    void allowsQuestionsUpToTheLimitAndRefusesTheNextWithRetryAfter() {
        AssistantAskLimiter limiter = limiter();

        limiter.chargeAsk(11L);
        limiter.chargeAsk(11L);
        limiter.chargeAsk(11L);

        assertThatThrownBy(() -> limiter.chargeAsk(11L))
                .isInstanceOf(TooManyAttemptsException.class)
                .satisfies(ex -> assertThat(((TooManyAttemptsException) ex).getRetryAfter())
                        .isGreaterThan(Duration.ZERO));
    }

    @Test
    void oneUsersLimitDoesNotSpendAnotherUsersAllowance() {
        props.getLimits().setAsksPerUser(2);
        AssistantAskLimiter limiter = limiter();

        limiter.chargeAsk(11L);
        limiter.chargeAsk(11L);
        assertThatThrownBy(() -> limiter.chargeAsk(11L)).isInstanceOf(TooManyAttemptsException.class);

        assertThatCode(() -> limiter.chargeAsk(22L)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.chargeAsk(22L)).doesNotThrowAnyException();
    }

    @Test
    void zeroLimitDisablesRateLimitingExplicitly() {
        props.getLimits().setAsksPerUser(0);
        AssistantAskLimiter limiter = limiter();

        for (int i = 0; i < 30; i++) {
            assertThatCode(() -> limiter.chargeAsk(11L)).doesNotThrowAnyException();
        }
    }

    @Test
    void anUnreachableBucketStoreFailsOpenWithoutBlockingCallers() {
        AttemptBuckets broken = (key, cfg) -> {
            throw new IllegalStateException("redis unreachable");
        };
        AssistantAskLimiter limiter = new AssistantAskLimiter(broken, props);

        assertThatCode(() -> limiter.chargeAsk(11L)).doesNotThrowAnyException();
    }

    @Test
    void rejectsUserWindowLongerThanInProcessBucketRetention() {
        props.getLimits().setUserWindow(Duration.ofHours(24));
        AssistantAskLimiter limiter = new AssistantAskLimiter(buckets, props, "caffeine", Duration.ofHours(1));

        assertThatThrownBy(limiter::validateWindow)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exceeds bucket retention")
                .hasMessageContaining("caffeine");
    }

    @Test
    void rejectsUserWindowLongerThanRedisRetentionWindow() {
        props.getLimits().setUserWindow(Duration.ofHours(2));
        AssistantAskLimiter limiter = new AssistantAskLimiter(buckets, props, "redis", Duration.ofHours(1));

        assertThatThrownBy(limiter::validateWindow)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exceeds bucket retention")
                .hasMessageContaining("redis");
    }

    @Test
    void acceptsUserWindowWithinActiveBucketRetention() {
        props.getLimits().setUserWindow(Duration.ofHours(6));
        AssistantAskLimiter inProcess = new AssistantAskLimiter(buckets, props, "caffeine", Duration.ofHours(1));
        assertThatCode(inProcess::validateWindow).doesNotThrowAnyException();

        props.getLimits().setUserWindow(Duration.ofHours(1));
        AssistantAskLimiter redis = new AssistantAskLimiter(buckets, props, "redis", Duration.ofHours(1));
        assertThatCode(redis::validateWindow).doesNotThrowAnyException();
    }
}
