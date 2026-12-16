package org.tornotron.echno_backend.modules.assistant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

@Schema(description = "The audited answer payload recorded for each asked question.")
public record QueryLogAnswerDto(
        @Schema(description = "A sentence for the person: what was found, or why not.") String message,
        @Schema(description = "Statements produced for the question, empty when clarified or declined.") List<StatementDto> statements,
        @Schema(description = "Clarification questions returned for CLARIFY outcomes.") List<String> clarification,
        @Schema(description = "Sources searched, one entry per non-denied provider.") List<String> lookedFor,
        @Schema(description = "Assumptions disclosed alongside the answer.") List<String> assumptions,
        @Schema(description = "Sources that could not be read for DEGRADED outcomes.") List<String> unavailableSources,
        @Schema(nullable = true, description = "Counts of draft statements dropped by the validator, omitted before generation runs.") Map<String, Integer> dropped
) {}
