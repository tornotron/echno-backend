package org.tornotron.echno_backend.inventoryTransaction.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Current stock of a single material, broken down by the storage locations that hold "
        + "it with the material totals.")
public record MaterialLocationStockDto(
        @Schema(description = "Material id.", example = "310")
        Long materialId,

        @Schema(description = "Material name.", example = "Portland Cement 53 grade")
        String materialName,

        @Schema(description = "Per-location stock lines for this material.")
        List<LocationStockDto> locationStock,

        @Schema(description = "Total quantity on hand across all locations.", example = "105.0")
        Double totalStock,

        @Schema(description = "Total value of stock on hand across all locations.", example = "41475.00")
        BigDecimal totalStockValue
) {
}
