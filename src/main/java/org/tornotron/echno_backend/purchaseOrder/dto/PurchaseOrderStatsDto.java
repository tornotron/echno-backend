package org.tornotron.echno_backend.purchaseOrder.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Purchase order counts and value over the same access filter as the purchase order listing (#1130).
 */
@Schema(description = "Counts and value of purchase orders.")
public record PurchaseOrderStatsDto(
        @Schema(description = "Every purchase order the caller can see that matches the filters, cancelled and "
                + "reversed ones included.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Approved, sent to the vendor or partially received: placed and still waiting for goods.")
        long open,
        @Schema(description = "Open, with an expected delivery date before today in the sites' zone.")
        long overdueDeliveries,
        @Schema(description = "Sum of the order totals, cancelled and reversed orders excluded.")
        BigDecimal orderedValue) {
}
