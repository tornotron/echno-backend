package org.tornotron.echno_backend.stockAdjustment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.stockAdjustment.enums.StockAdjustmentSourceType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A stock adjustment document correcting on-hand quantities of materials against a physical count, with its workflow and audit fields.")
public record StockAdjustmentDto(
        @Schema(description = "Id of the stock adjustment.", example = "14")
        Long id,

        @Schema(description = "Unique adjustment document number.", example = "SA-2026-0014")
        String adjustmentNumber,

        @Schema(description = "Type of adjustment.", example = "PHYSICAL_COUNT")
        String type,

        @Schema(description = "Status of the adjustment document.", example = "APPROVED")
        String status,

        @Schema(description = "Id of the storage location the adjustment applies to.", example = "7")
        Long locationId,

        @Schema(description = "Name of the storage location.", example = "Main Site Store")
        String locationName,

        @Schema(description = "Id of the project the adjustment applies to.", example = "4")
        Long projectId,

        @Schema(description = "Name of the project.", example = "Riverside Towers Phase 2")
        String projectName,

        @Schema(description = "Id of the owning organization.", example = "1")
        Long organizationId,

        @Schema(description = "Date the adjustment document was raised.", example = "2026-01-15")
        LocalDate adjustmentDate,

        @Schema(description = "Date the adjustment takes effect on the stock ledger.", example = "2026-01-15")
        LocalDate effectiveDate,

        @Schema(description = "Total monetary value of the adjustment across all line items.", example = "18500.00")
        BigDecimal totalAdjustmentValue,

        @Schema(description = "Primary reason category for the adjustment.", example = "PHYSICAL_COUNT_VARIANCE")
        String primaryReason,

        @Schema(description = "The kind of document this adjustment was raised to answer, null where it "
                + "answers none. SITE_TRANSFER means the adjustment closes the open variance a transfer "
                + "received short left behind, and the transfer it closes is sourceDocumentId. Always "
                + "set together with that field.",
                example = "SITE_TRANSFER", nullable = true)
        StockAdjustmentSourceType sourceDocumentType,

        @Schema(description = "Id of the document named by sourceDocumentType, within that kind. Null "
                + "wherever the type is null.", example = "31", nullable = true)
        Long sourceDocumentId,

        @Schema(description = "Justification for the adjustment.", example = "Quarterly physical count found a shortfall in River Sand at Main Site Store")
        String justification,

        @Schema(description = "Date the physical count was performed.", example = "2026-01-14")
        LocalDate physicalCountDate,

        @Schema(description = "Id of the employee who performed the physical count.", example = "18")
        Long physicalCountBy,

        @Schema(description = "Method used to perform the physical count.", example = "FULL_COUNT")
        String countMethod,

        @Schema(description = "Id of the user who submitted the adjustment.", example = "18")
        Long submittedBy,

        @Schema(description = "Name of the user who submitted the adjustment, or their email where the "
                + "account carries no name. Reads \"User #<id>\" when the account has since been "
                + "deleted; null only when the adjustment was never submitted.",
                example = "Anand Rajashekar", nullable = true)
        String submittedByName,

        @Schema(description = "Date and time the adjustment was submitted.", example = "2026-01-15T10:00:00")
        LocalDateTime submittedAt,

        @Schema(description = "Id of the user who approved the adjustment.", example = "3")
        Long approvedBy,

        @Schema(description = "Name of the user who approved the adjustment, or their email where the "
                + "account carries no name. Reads \"User #<id>\" when the account has since been "
                + "deleted; null only when the adjustment was never approved.",
                example = "Aneesh Johny", nullable = true)
        String approvedByName,

        @Schema(description = "Date and time the adjustment was approved.", example = "2026-01-16T09:00:00")
        LocalDateTime approvedAt,

        @Schema(description = "Id of the user who rejected the adjustment, if it was rejected.", example = "3")
        Long rejectedBy,

        @Schema(description = "Name of the user who rejected the adjustment, or their email where the "
                + "account carries no name. Reads \"User #<id>\" when the account has since been "
                + "deleted; null only when the adjustment was never rejected.",
                example = "Aneesh Johny", nullable = true)
        String rejectedByName,

        @Schema(description = "Date and time the adjustment was rejected, if it was rejected.", example = "2026-01-16T09:00:00")
        LocalDateTime rejectedAt,

        @Schema(description = "Reason given for rejecting the adjustment.", example = "Variance not supported by the count sheet")
        String rejectionReason,

        @Schema(description = "Id of the user who processed the adjustment.", example = "3")
        Long processedBy,

        @Schema(description = "Name of the user who processed the adjustment, or their email where the "
                + "account carries no name. Reads \"User #<id>\" when the account has since been "
                + "deleted; null only when the adjustment was never processed.",
                example = "Aneesh Johny", nullable = true)
        String processedByName,

        @Schema(description = "Date and time the adjustment was processed.", example = "2026-01-16T11:00:00")
        LocalDateTime processedAt,

        @Schema(description = "Total variance quantity across all line items.", example = "-120.0")
        Double totalVarianceQuantity,

        @Schema(description = "Line items, one per material, listing the system quantity, the counted quantity, and the variance.")
        List<StockAdjustmentLineItemDto> lineItems,

        @Schema(description = "Date and time the record was created.", example = "2026-01-15T09:45:00")
        LocalDateTime createdAt,

        @Schema(description = "Date and time the record was last updated.", example = "2026-01-16T11:00:00")
        LocalDateTime updatedAt
) {
}
