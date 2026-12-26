package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.Candidate;
import org.tornotron.echno_backend.modules.documentingestion.domain.CandidateFlag;
import org.tornotron.echno_backend.modules.documentingestion.domain.CandidateKind;
import org.tornotron.echno_backend.modules.documentingestion.domain.CandidateStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.ExtractionMethod;

/** A candidate as the review screen shows it, with every source beside it. */
@Schema(description = "A value read from a document, awaiting or past review.")
public record CandidateDto(@Schema(description = "Candidate id.") UUID id, @Schema(description = "Id of the package.") UUID packageId, @Schema(description = "Source document.") UUID documentId, @Schema(description = "Document segment it came from, or null.") UUID segmentId, @Schema(description = "What sort of value this is.") CandidateKind kind,
                           @Schema(description = "Key that matches the same item across revisions.")
                           String naturalKey, @Schema(description = "Values as read; keys depend on kind.") Map<String, Object> payload, @Schema(description = "Values as accepted, after any edit; null until accepted.") Map<String, Object> acceptedPayload,
                           @Schema(description = "Warnings to acknowledge.")
                           List<CandidateFlag> flags, @Schema(description = "Flag codes the reviewer acknowledged.") List<String> acknowledgedFlags, @Schema(description = "DETERMINISTIC, LLM or OCR_LLM.") ExtractionMethod method,
                           @Schema(description = "PROPOSED, ACCEPTED, REJECTED, APPLIED, APPLY_FAILED or SUPERSEDED.")
                           CandidateStatus status, @Schema(description = "Earlier candidate this replaces, or null.") UUID supersedesCandidateId, @Schema(description = "Employee id of the reviewer, or null.") Long reviewedBy,
                           @Schema(description = "UTC time of review, or null.")
                           LocalDateTime reviewedAt, @Schema(description = "Kind of record it was applied to, or null.") String appliedTargetType, @Schema(description = "Id of the record it was applied to, or null.") String appliedTargetId,
                           @Schema(description = "Why applying failed, or null.")
                           String applyError,
                           @Schema(description = "When a change was refused because its record was edited by hand "
                                   + "after it was applied: the value on the record at that apply", nullable = true)
                           String conflictRecordValue,
                           @Schema(description = "When a change was refused because its record was edited by hand "
                                   + "after it was applied: the value last applied to the record", nullable = true)
                           String conflictAppliedValue,
                           @Schema(description = "Places in the documents it came from.")
                           List<SourceRefDto> sources) {

    public static CandidateDto of(Candidate c, List<SourceRefDto> sources) {
        return new CandidateDto(c.getId(), c.getPackageId(), c.getDocumentId(), c.getSegmentId(), c.getKind(),
                c.getNaturalKey(), c.getPayload(), c.getAcceptedPayload(), c.getFlags(), c.getAcknowledgedFlags(),
                c.getMethod(), c.getStatus(), c.getSupersedesCandidateId(), c.getReviewedBy(), c.getReviewedAt(),
                c.getAppliedTargetType(), c.getAppliedTargetId(), c.getApplyError(), c.getConflictRecordValue(),
                c.getConflictAppliedValue(), sources);
    }
}
