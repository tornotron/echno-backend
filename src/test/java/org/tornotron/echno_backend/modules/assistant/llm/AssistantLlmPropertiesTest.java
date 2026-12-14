package org.tornotron.echno_backend.modules.assistant.llm;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Ensures the API key is never included in logged representations of {@link AssistantLlmProperties}. */
class AssistantLlmPropertiesTest {

    @Test
    void apiKeyIsExcludedFromToString() {
        AssistantLlmProperties properties = new AssistantLlmProperties();
        String secret = "sk-test-secret-do-not-log-12345";
        properties.setApiKey(secret);

        assertThat(properties.getApiKey()).isEqualTo(secret);
        assertThat(properties.toString()).doesNotContain(secret).doesNotContain("apiKey");
    }
}
