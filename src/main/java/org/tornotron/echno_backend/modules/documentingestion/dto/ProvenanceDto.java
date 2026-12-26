package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.Provenance;

/** Where one field of a live record came from. {@code source} is null when it was entered by hand. */
@Schema(description = "Which source a field of a live record came from.")
public record ProvenanceDto(@Schema(description = "Provenance id.") UUID id, @Schema(description = "Kind of record.") String targetType, @Schema(description = "Id of the record.") String targetId, @Schema(description = "Field of the record.") String targetField, @Schema(description = "Value as read from the document.") String valueExtracted,
                            @Schema(description = "Value as accepted.")
                            String valueAccepted, @Schema(description = "True if a person typed the value.") boolean enteredByHand, @Schema(description = "Candidate the value came from.") UUID candidateId, @Schema(description = "Employee id of who accepted it.") Long acceptedBy,
                            @Schema(description = "UTC time the value was accepted.")
                            LocalDateTime acceptedAt, @Schema(description = "Employee id of who applied it.") Long appliedBy, @Schema(description = "UTC time it was written to the record.") LocalDateTime appliedAt, @Schema(description = "Place in the documents, or null.") SourceRefDto source) {

    public static ProvenanceDto of(Provenance p, SourceRefDto source) {
        return new ProvenanceDto(p.getId(), p.getTargetType(), p.getTargetId(), p.getTargetField(),
                p.getValueExtracted(), p.getValueAccepted(), p.isEnteredByHand(), p.getCandidateId(),
                p.getAcceptedBy(), p.getAcceptedAt(), p.getAppliedBy(), p.getAppliedAt(), source);
    }
}
