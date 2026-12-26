package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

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
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "The short form of a vendor.")
public class VendorSummaryDto {

    @Schema(description = "Id of the vendor.")
    private Long vendorId;
    @Schema(description = "Vendor name.")
    private String vendorName;

    // Purchase Order summaries
    @Schema(description = "Number of purchase orders.")
    private long purchaseOrderCount;
    @Schema(description = "Value of purchase orders, in rupees.")
    private BigDecimal totalPurchaseOrderValue;

    // Payable summaries
    @Schema(description = "Rupees recorded as payable.")
    private BigDecimal totalAmountRecorded;
    @Schema(description = "Rupees paid.")
    private BigDecimal totalAmountPaid;
    @Schema(description = "Rupees still owed.")
    private BigDecimal outstandingAmount;

    // GRN summaries
    @Schema(description = "Number of goods received notes.")
    private long grnCount;
    @Schema(description = "Rupees invoiced.")
    private BigDecimal totalInvoiceAmount;
}
