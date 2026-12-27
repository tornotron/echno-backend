package org.tornotron.echno_backend.inventoryTransaction.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(description = "Current stock of one material held at a single storage location, with its on-hand "
        + "quantity and value.")
public record LocationStockDto(
        @Schema(description = "Storage location id.", example = "7")
        Long storageLocationId,

        @Schema(description = "Storage location name.", example = "Site A main store")
        String storageLocationName,

        @Schema(description = "Project the stock at this location belongs to.", example = "42")
        Long projectId,

        @Schema(description = "Project name.", example = "Tower B fit-out")
        String projectName,

        @Schema(description = "Quantity on hand at this location.", example = "60.0")
        Double stock,

        @Schema(description = "Value of the on-hand quantity at this location.", example = "23700.00")
        BigDecimal stockValue
) {
}
