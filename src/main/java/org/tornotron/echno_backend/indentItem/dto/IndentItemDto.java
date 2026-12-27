package org.tornotron.echno_backend.indentItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.material.dto.MaterialDto;

@Schema(description = "A material line of an indent.")
public record IndentItemDto(
        @Schema(description = "Indent line id.")
        Long id,

        @Schema(description = "The material wanted.")
        MaterialDto material,

        @Schema(description = "Extra specification of the material.")
        String additionalSpecifications,

        @Schema(description = "Quantity requested.")
        Integer requestedQuantity,

        @Schema(description = "Quantity ordered so far.")
        Integer orderedQuantity,

        @Schema(description = "Free-text remarks.")
        String remarks,

        @Schema(description = "Whether a purchase order covers the line.")
        Boolean convertedToPurchaseOrder,

        @Schema(description = "Number of that purchase order, or null.")
        String linkedPurchaseOrderNumber
) {
}
