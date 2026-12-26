package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.LlmCall;
import org.tornotron.echno_backend.modules.documentingestion.domain.LlmCallOutcome;
import org.tornotron.echno_backend.modules.documentingestion.extraction.llm.ChunkPages;

@Schema(description = "One call that sent pages of a document to the outside AI service. Holds no document text.")
public record LlmCallDto(
        @Schema(description = "Call id.")
        UUID id,
        @Schema(description = "Id of the package.")
        UUID packageId,
        @Schema(description = "Document whose pages were sent.")
        UUID documentId,
        @Schema(description = "Extract job it belongs to.")
        UUID jobId,
        @Schema(description = "Which reader made the call.")
        String extractorKey,
        @Schema(description = "Which part of the document was sent.")
        String chunkKey,
        @Schema(description = "Attempt number for this chunk.")
        int callNumber,
        @Schema(description = "The pages that were sent") List<Integer> pages,
        @Schema(description = "Model asked for.", nullable = true) String model,
        @Schema(description = "Model version the provider reported, or null.", nullable = true) String modelVersion,
        @Schema(description = "Version of the prompt.")
        String promptVersion,
        @Schema(description = "Tokens sent.", nullable = true) Integer promptTokens,
        @Schema(description = "Tokens in the answer.", nullable = true) Integer completionTokens,
        @Schema(description = "Null when the configured rates are zero", nullable = true) BigDecimal estimatedCostUsd,
        @Schema(description = "Provider's stop reason, or null.", nullable = true) String finishReason,
        @Schema(description = "Duration in milliseconds.")
        long latencyMs,
        @Schema(description = "How the call ended.")
        LlmCallOutcome outcome,
        @Schema(description = "UTC time of the call.")
        LocalDateTime calledAt) {

    public static LlmCallDto of(LlmCall c) {
        return new LlmCallDto(c.getId(), c.getPackageId(), c.getDocumentId(), c.getJobId(), c.getExtractorKey(),
                c.getChunkKey(), c.getCallNumber(), ChunkPages.parse(c.getPages()), c.getModel(), c.getModelVersion(),
                c.getPromptVersion(), c.getPromptTokens(), c.getCompletionTokens(), c.getEstimatedCostUsd(),
                c.getFinishReason(), c.getLatencyMs(), c.getOutcome(), c.getCalledAt());
    }
}
