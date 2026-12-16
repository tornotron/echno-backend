package org.tornotron.echno_backend.modules.assistant.llm;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;

class HttpLlmClientTest {

    @Test
    void zeroOrNegativeRemainingBudgetFailsFastAsUnavailable() {
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        HttpLlmClient client = new HttpLlmClient(props, new AssistantProperties());

        assertThatThrownBy(() -> client.chat("sys", "usr", Duration.ZERO))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("too long");
    }

    @Test
    void embedFailsFastWhenUnconfigured() {
        HttpLlmClient client = new HttpLlmClient(new AssistantLlmProperties(), new AssistantProperties());

        assertThatThrownBy(() -> client.embed(List.of("hello")))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("not configured");
    }
}
