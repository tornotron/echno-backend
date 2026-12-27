package org.tornotron.echno_backend.purchaseOrderItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * A purchase order line as the item endpoints serve it. A field without
 * {@code nullable = true} is one the schema, the mapper or the service behind it establishes
 * as always present; see {@code ReviewedResponseSchemas} for which is which.
 */
@Schema(description = "A purchase order line item, returned standalone by the item endpoints.")
public record PurchaseOrderItemResponseDto(
        @Schema(description = "Purchase order item id.", example = "512")
        Long id,

        @Schema(description = "Id of the purchase order this item belongs to.", example = "204")
        Long purchaseOrderId,

        @Schema(description = "Number of the parent purchase order.", example = "PO-2026-0042")
        String poNumber,

        @Schema(description = "Id of the material being ordered.", example = "44")
        Long materialId,

        @Schema(description = "Name of the material.", example = "TMT Bar Fe 500D, 12mm")
        String materialName,

        @Schema(description = "Id of the source indent item this line was converted from. Null on a "
                + "line entered directly rather than from an indent.", example = "31", nullable = true)
        Long indentItemId,

        @Schema(description = "Quantity ordered.", example = "500")
        Integer orderedQuantity,

        @Schema(description = "Quantity received against this line so far.", example = "0")
        Integer receivedQuantity,

        @Schema(description = "Unit price in INR. Null where no price was agreed when the line was "
                + "raised, which is not the same as a price of zero.", example = "62.50",
                nullable = true)
        BigDecimal unitPrice,

        @Schema(description = "Total price for this line in INR. The server computes it on every "
                + "write, treating a missing unit price as zero, so a zero means no price was agreed "
                + "rather than a line that costs nothing. The column still permits null, so a row "
                + "written outside the application can carry none.", example = "31250.00",
                nullable = true)
        BigDecimal totalPrice,

        @Schema(description = "Free-text remarks on this line item. Null where none were written.",
                example = "IS 1786 grade, mill test certificate required", nullable = true)
        String remarks
) {
}
