package org.tornotron.echno_backend.inventoryTransaction.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Current stock held at a single storage location, broken down by material with the "
        + "location totals.")
public record InventoryMaterialStockDto(
        @Schema(description = "Storage location id.", example = "7")
        Long storageLocationId,

        @Schema(description = "Storage location name.", example = "Site A main store")
        String storageLocationName,

        @Schema(description = "Project the storage location belongs to.", example = "42")
        Long projectId,

        @Schema(description = "Per-material stock lines held at this location.")
        List<StockDto> materialStock,

        @Schema(description = "Total quantity on hand across all materials at this location.", example = "265.0")
        Double totalStock,

        @Schema(description = "Total value of stock on hand at this location.", example = "108900.00")
        BigDecimal totalStockValue
) {
}
