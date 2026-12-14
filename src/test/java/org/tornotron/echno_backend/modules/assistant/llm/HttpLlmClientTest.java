package org.tornotron.echno_backend.modules.assistant.llm;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class HttpLlmClientTest {

    @Test
    void zeroOrNegativeRemainingBudgetFailsFastAsUnavailable() {
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        HttpLlmClient client = new HttpLlmClient(props);

        assertThatThrownBy(() -> client.chat("sys", "usr", Duration.ZERO))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("too long");
    }
}
