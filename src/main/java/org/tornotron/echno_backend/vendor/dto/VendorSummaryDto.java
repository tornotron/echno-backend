package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * Purchase, payable and receipt totals for one vendor.
 *
 * <p>No field here admits null. The counts are {@code COUNT}, which is zero over no rows, and
 * every money total is summed under a {@code COALESCE(..., 0)} in
 * {@link org.tornotron.echno_backend.vendor.VendorSummaryService}, so a vendor with no purchase
 * orders reports zero rather than the null a bare {@code SUM} would return. See
 * {@code ReviewedResponseSchemas}.
 */
@Schema(description = "The short form of a vendor.")
public record VendorSummaryDto(
        @Schema(description = "Id of the vendor.")
        Long vendorId,

        @Schema(description = "Vendor name.")
        String vendorName,

        // Purchase Order summaries
        @Schema(description = "Number of purchase orders.")
        long purchaseOrderCount,

        @Schema(description = "Value of purchase orders, in rupees.")
        BigDecimal totalPurchaseOrderValue,

        // Payable summaries
        @Schema(description = "Rupees recorded as payable.")
        BigDecimal totalAmountRecorded,

        @Schema(description = "Rupees paid.")
        BigDecimal totalAmountPaid,

        @Schema(description = "Rupees still owed.")
        BigDecimal outstandingAmount,

        // GRN summaries
        @Schema(description = "Number of goods received notes.")
        long grnCount,

        @Schema(description = "Rupees invoiced.")
        BigDecimal totalInvoiceAmount
) {
}
