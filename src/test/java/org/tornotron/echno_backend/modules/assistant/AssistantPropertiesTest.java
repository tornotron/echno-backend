package org.tornotron.echno_backend.modules.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Ensures embeddings credentials are excluded from logs and Stage 3 defaults stay safe. */
class AssistantPropertiesTest {

    @Test
    void embeddingsApiKeyIsExcludedFromToString() {
        AssistantProperties properties = new AssistantProperties();
        String secret = "sk-embed-secret-do-not-log-67890";
        properties.getEmbeddings().setApiKey(secret);

        assertThat(properties.getEmbeddings().getApiKey()).isEqualTo(secret);
        assertThat(properties.getEmbeddings().toString()).doesNotContain(secret).doesNotContain("apiKey");
        assertThat(properties.toString()).doesNotContain(secret);
    }

    @Test
    void limitsHaveNonZeroDefaultsOutOfTheBox() {
        AssistantProperties properties = new AssistantProperties();

        assertThat(properties.getLimits().getAsksPerUser()).isEqualTo(20);
        assertThat(properties.getLimits().getUserWindow()).isEqualTo(Duration.ofHours(1));
        assertThat(properties.getLimits().getOrgDailyTokenCap()).isEqualTo(200_000L);
    }
}
