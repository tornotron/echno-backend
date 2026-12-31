package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Vendor counts and money figures for the vendor screen (#1130).
 */
@Schema(description = "Counts of vendors, with what has been ordered from them and what is owed.")
public record VendorStatsDto(
        @Schema(description = "Every vendor in the organization.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Count per vendor type, keyed by the type name. Every type is present, zero when none match.")
        Map<String, Long> byType,
        @Schema(description = "Status ACTIVE.")
        long active,
        @Schema(nullable = true, description = "Sum of the purchase order totals the caller can see, cancelled and "
                + "reversed orders excluded. Null when the caller may read no purchase orders.")
        BigDecimal purchaseValue,
        @Schema(nullable = true, description = "Sum of recorded minus paid over the outstanding payables the caller "
                + "can see. Null when the caller may read no payables.")
        BigDecimal outstanding) {
}
