package org.tornotron.echno_backend.material.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@Schema(description = "A material with its stock scoped to the organization, a project or a storage "
        + "location, depending on which lookup was used.")
public record MaterialWithStockDto(
        @Schema(description = "Material id.", example = "12")
        Long id,

        @Schema(description = "Stock keeping unit code.", example = "TMT-12MM-001")
        String sku,

        @Schema(description = "Name of the material.", example = "TMT Bar 12mm")
        String materialName,

        @Schema(description = "Unit of measure for the material.", example = "kg")
        String unit,

        @Schema(description = "Current stock at the requested scope.", example = "1250")
        Double currentStock,

        @Schema(description = "Current stock valued at unit cost.", example = "78125.00")
        BigDecimal stockValue
) {
}
