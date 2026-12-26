package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.TenderProfile;

/**
 * A package's tender profile: the accepted facts {@code Project} has no field for. Each value is as
 * printed; a typed value beside it is set only when the text reads plainly as one. Provenance for each
 * field is at {@code GET /provenance?targetType=TENDER_PROFILE&targetId=<id>}.
 */
@Schema(description = "The accepted facts of a tender that a project has no field for, each as printed, with a "
        + "typed value where the text reads plainly as an amount, a date or a number of days.")
public record TenderProfileDto(@Schema(description = "Profile id.") UUID id, @Schema(description = "Id of the package.") UUID packageId, @Schema(description = "Id of the project.") Long projectId, @Schema(description = "Client named in the tender.") String client, @Schema(description = "Estimated cost as printed.") String estimatedValueText,
                               @Schema(description = "Estimated cost of work in rupees, or null.")
                               BigDecimal estimatedValue, @Schema(description = "Earnest money deposit as printed.") String emdText, @Schema(description = "Earnest money deposit in rupees, or null.") BigDecimal emdAmount, @Schema(description = "Tender fee as printed.") String tenderFeeText,
                               @Schema(description = "Tender fee in rupees, or null.")
                               BigDecimal tenderFeeAmount, @Schema(description = "Bid deadline as printed.") String bidDueText, @Schema(description = "Bid deadline as a typed date-time, or null if not parsed.") LocalDateTime bidDueAt,
                               @Schema(description = "Bid validity as printed.")
                               String bidValidityText, @Schema(description = "Days the bid must stay valid, or null.") Integer bidValidityDays, @Schema(description = "Contract duration as printed.") String durationText, @Schema(description = "Consultant named in the tender.") String consultant,
                               @Schema(description = "Engineer named in the tender.")
                               String engineer, @Schema(description = "Scope of work.") String scope, @Schema(description = "UTC time of the last change.") LocalDateTime updatedAt) {

    public static TenderProfileDto of(TenderProfile t) {
        return new TenderProfileDto(t.getId(), t.getPackageId(), t.getProjectId(), t.getClient(),
                t.getEstimatedValueText(), t.getEstimatedValue(), t.getEmdText(), t.getEmdAmount(),
                t.getTenderFeeText(), t.getTenderFeeAmount(), t.getBidDueText(), t.getBidDueAt(),
                t.getBidValidityText(), t.getBidValidityDays(), t.getDurationText(), t.getConsultant(),
                t.getEngineer(), t.getScope(), t.getUpdatedAt());
    }
}
