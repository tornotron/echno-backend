package org.tornotron.echno_backend.goodsReceivedNote.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Goods receipt figures for a period, counted in the database over the same access filter as the
 * listing (#1130).
 */
@Schema(description = "Goods receipt figures.")
public record GrnStatsDto(
        @Schema(description = "Receipts in the period that the caller can see, reversed ones included.")
        long total,
        @Schema(description = "Receipts among them that have been reversed.")
        long reversed,
        @Schema(description = "Receipts, reversed ones excluded, that were acknowledged as taking a purchase order "
                + "past its quantity.")
        long overReceipts,
        @Schema(description = "Sum of the invoice amounts recorded on the receipts, reversed ones excluded.")
        double invoiceAmount,
        @Schema(nullable = true, description = "The same figures for the period of equal length just before. "
                + "Present only when both from and to are given.")
        GrnStatsDto previousPeriod) {
}
