package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.CheckItemStatus;
import org.tornotron.echno_backend.modules.inspections.DefectSeverity;
import org.tornotron.echno_backend.modules.inspections.ObservationOutcomeKind;
import org.tornotron.echno_backend.modules.inspections.ObservationRejectReason;
import org.tornotron.echno_backend.modules.inspections.ObservationReviewDecision;
import java.util.List;

import java.util.UUID;

@Schema(description = "The human decision on a pending observation. One decision per observation; "
        + "a second one is refused with 409.")
public record ReviewObservationRequest(
        @Schema(description = "ACCEPT, MODIFY or REJECT.")
        @NotNull ObservationReviewDecision decision,
        @Schema(description = "Reviewer's note. Required on REJECT.", nullable = true)
        @Size(max = 4000) String note,
        @Schema(description = "The reviewer's edits, for MODIFY. The proposal columns are left as the "
                + "producer wrote them; the edits are stored as a diff.", nullable = true)
        @Valid Changes changes,
        @Schema(description = "What the observation becomes. Ignored on REJECT.", nullable = true)
        @Valid Outcome outcome,
        @Schema(description = "REJECT only. Required when the observation has regions from its producer. "
                + "false-positive marks the rejected regions as negative training examples; the other "
                + "reasons keep them out of training.", nullable = true)
        ObservationRejectReason rejectReason
) {

    @Schema(description = "Fields the reviewer changed. Only the ones set are compared to the proposal.")
    public record Changes(
            @Schema(description = "New title, or null to keep.")
            @Size(max = 200) String title,
            @Schema(description = "New description, or null to keep.")
            @Size(max = 4000) String description,
            @Schema(description = "New severity, or null to keep.")
            DefectSeverity severity,
            @Schema(description = "New site structure node, or null to keep.")
            UUID spatialNodeId,
            @Schema(description = "New category label, or null to keep.")
            @Size(max = 200) String category,
            @Schema(description = "Edits to the regions, applied in order. Producer rows are never changed in "
                    + "place: replace and remove retire them. A MODIFY that would leave no active region on an "
                    + "observation that had producer regions is refused; reject it instead.", nullable = true)
            @Valid @Size(max = 50) List<RegionEditOp> regions
    ) {}

    @Schema(description = "The outcome to link. kind decides which of the other fields are read: "
            + "CHECK_ITEM reads checkItemId and status; DEFECT reads defectId (attach) or defect "
            + "(create, needs the observation on an inspection); INSPECTION reads inspectionId. NCR is not "
            + "chosen here: an NCR raised through the NCR endpoint links its observation itself, and a "
            + "review naming it is refused with 400.")
    public record Outcome(
            @Schema(description = "What the observation becomes: NONE, CHECK_ITEM, DEFECT or INSPECTION.")
            @NotNull ObservationOutcomeKind kind,
            @Schema(description = "CHECK_ITEM: id of the check item.")
            UUID checkItemId,
            @Schema(description = "CHECK_ITEM: result to set on the check item.")
            CheckItemStatus status,
            @Schema(description = "DEFECT: existing defect to attach.")
            UUID defectId,
            @Schema(description = "DEFECT: the defect to create, when not attaching one.")
            @Valid InspectionDefectRequest defect,
            @Schema(description = "INSPECTION: id of the inspection to link.")
            UUID inspectionId
    ) {
        public static Outcome none() {
            return new Outcome(ObservationOutcomeKind.NONE, null, null, null, null, null);
        }
    }
}
