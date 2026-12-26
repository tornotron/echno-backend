package org.tornotron.echno_backend.indentItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

@Schema(description = "Changes to an indent line.")
public record IndentItemUpdateDto(
        @Schema(description = "Id of the material.")
        Long materialId,

        @Schema(description = "Extra specification of the material wanted.")
        String additionalSpecifications,

        @Schema(description = "Quantity requested, in the material's unit.")
        @Positive(message = "Requested quantity must be positive")
        Integer requestedQuantity,

        @Schema(description = "Quantity ordered so far, in the material's unit.")
        Integer orderedQuantity,

        @Schema(description = "Free-text remarks.")
        String remarks
) {
}
