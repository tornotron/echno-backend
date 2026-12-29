package org.tornotron.echno_backend.purchaseOrderItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;

@Schema(description = "Payload to add a line item to a purchase order.")
public record PurchaseOrderItemCreationDto(
        @Schema(description = "Id of the purchase order this item belongs to.", example = "204")
        Long purchaseOrderId,

        @Schema(description = "Id of the material being ordered.", example = "44")
        @NotNull(message = "Material ID is required")
        Long materialId,

        @Schema(description = "Id of the source indent item this line was converted from, if any.", example = "31")
        Long indentItemId,

        @Schema(description = "Quantity ordered.", example = "500")
        @NotNull(message = "Ordered quantity is required")
        @Min(value = 1, message = "Ordered quantity must be at least 1")
        Integer orderedQuantity,

        @Schema(description = "Unit price in INR. Required. Zero is allowed, for a line supplied free "
                + "of charge, but it has to be sent deliberately: an empty price field is rejected "
                + "rather than treated as zero, which is how orders were being saved with a total of "
                + "nothing.", example = "62.50")
        @NotNull(message = "Unit price is required")
        @PositiveOrZero(message = "Unit price cannot be negative")
        BigDecimal unitPrice,

        @Schema(description = "Total price for this line in INR. Ignored: the server computes it as "
                + "unit price times ordered quantity.", example = "31250.00")
        BigDecimal totalPrice,

        @Schema(description = "Free-text remarks on this line item.", example = "IS 1786 grade, mill test certificate required")
        String remarks
) {
}
