package org.tornotron.echno_backend.inventoryTransaction.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(description = "Current stock of one material at a storage location, with its on-hand quantity and value.")
public record StockDto(
        @Schema(description = "Material name.", example = "Portland Cement 53 grade")
        String materialName,

        @Schema(description = "Material id.", example = "310")
        Long materialId,

        @Schema(description = "Unit of measure the quantity is expressed in.", example = "bag")
        String unit,

        @Schema(description = "Quantity on hand.", example = "105.0")
        Double stock,

        @Schema(description = "Value of the on-hand quantity.", example = "41475.00")
        BigDecimal stockValue
) {
}
