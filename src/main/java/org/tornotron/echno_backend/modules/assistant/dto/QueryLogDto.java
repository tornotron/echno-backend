package org.tornotron.echno_backend.modules.assistant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.tornotron.echno_backend.modules.assistant.domain.AskOutcome;

@Schema(description = "One audited question: what was asked, how it ended, what was looked at, and what it cost.")
public record QueryLogDto(
        @Schema(description = "Log entry id.")
        UUID id,
        @Schema(description = "Id of the user who asked.")
        Long userId,
        @Schema(nullable = true, description = "Resolved project id, or null when the question did not resolve to a project.") Long projectId,
        @Schema(description = "Question as asked.")
        String question,
        @Schema(description = "How the question ended.")
        AskOutcome outcome,
        @Schema(description = "The statements, clarification or decline as shown to the person.",
                implementation = QueryLogAnswerDto.class) Map<String, Object> answer,
        @Schema(description = "Data sources consulted.")
        List<String> providersSelected,
        @Schema(description = "Evidence gathered.")
        List<String> evidenceIds,
        @Schema(nullable = true, description = "Model id used for the call, or null if no model call ran.") String llmModel,
        @Schema(nullable = true, description = "Model version reported by the client, or null if unset or uncalled.") String llmModelVersion,
        @Schema(description = "Tokens sent.")
        int promptTokens,
        @Schema(description = "Tokens generated.")
        int completionTokens,
        @Schema(description = "Tokens used for embeddings.")
        int embeddingTokens,
        @Schema(description = "Estimated cost in millionths of the billing currency; zero when no price is configured.")
        long estimatedCostMicros,
        @Schema(description = "Time taken in milliseconds.")
        long latencyMs,
        @Schema(description = "UTC instant the question was asked.")
        Instant createdAt
) {
    public QueryLogDto(UUID id, Long userId, Long projectId, String question, AskOutcome outcome,
                       Map<String, Object> answer, List<String> providersSelected, List<String> evidenceIds,
                       String llmModel, String llmModelVersion, int promptTokens, int completionTokens,
                       long estimatedCostMicros, long latencyMs, Instant createdAt) {
        this(id, userId, projectId, question, outcome, answer, providersSelected, evidenceIds,
                llmModel, llmModelVersion, promptTokens, completionTokens, 0, estimatedCostMicros, latencyMs, createdAt);
    }
}
