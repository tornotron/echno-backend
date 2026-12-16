package org.tornotron.echno_backend.modules.assistant.llm;

import java.time.Duration;
import java.util.List;

/**
 * The one door to a language model. The pipeline asks it for text and reads the answer as JSON
 * itself, so a different endpoint, or the fake the tests use, changes nothing around it.
 */
public interface AssistantLlmClient {

    /**
     * Whether a call can be made at all, decided from configuration with no network call. False is
     * a state to report ("the assistant is not configured"), not a failure to retry.
     */
    boolean isConfigured();

    /**
     * One chat completion.
     *
     * @throws LlmUnavailableException when the model could not be reached or answered with an
     *                                 error, with a message safe to show a caller
     */
    LlmResponse chat(String system, String user);

    /**
     * One chat completion bounded by {@code timeout} when supported by the client.
     */
    default LlmResponse chat(String system, String user, Duration timeout) {
        return chat(system, user);
    }

    /**
     * Embeds a batch of texts and returns both the ordered vectors and reported token usage.
     *
     * @throws UnsupportedOperationException if this client does not implement embeddings
     * @throws LlmUnavailableException       when the embeddings endpoint could not be reached,
     *                                       was misconfigured, or returned an invalid response
     */
    default EmbeddingResponse embedWithUsage(List<String> texts) {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not support embeddings.");
    }

    /**
     * Embeds a list of texts into vector representations in input order.
     */
    default List<float[]> embed(List<String> texts) {
        return embedWithUsage(texts).vectors();
    }

    /**
     * Embeds a single text string into a vector representation.
     */
    default float[] embed(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Cannot embed blank text.");
        }
        return embed(List.of(text)).get(0);
    }
}
