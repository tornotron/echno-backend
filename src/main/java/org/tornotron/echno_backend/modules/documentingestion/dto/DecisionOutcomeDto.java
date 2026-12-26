package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** What became of one decision. A bulk accept reports each row rather than failing as a whole. */
@Schema(description = "What became of one review decision.")
public record DecisionOutcomeDto(@Schema(description = "Id of the candidate.") UUID candidateId, @Schema(description = "What happened to the decision.") Outcome outcome, @Schema(description = "Explanation when not applied as asked, or null.") String message) {

    public enum Outcome {
        ACCEPTED, REJECTED, SKIPPED_FLAGGED, REFUSED_NO_SOURCE, REFUSED_STATE, REFUSED_ROLE, NOT_FOUND
    }
}
