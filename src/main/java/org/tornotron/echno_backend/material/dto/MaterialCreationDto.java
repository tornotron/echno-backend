package org.tornotron.echno_backend.material.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import org.tornotron.echno_backend.common.customAnnotation.ValidOpeningStock;

@Schema(description = "Payload to create a material in the inventory catalogue, optionally with an "
        + "opening stock at a project and storage location.")
@ValidOpeningStock
public record MaterialCreationDto(
        @Schema(description = "Stock keeping unit code, unique within the organization.", example = "CEM-OPC53-001")
        @Size(max = 50, message = "SKU must not exceed 50 characters")
        String sku,

        @Schema(description = "Name of the material.", example = "OPC 53 Grade Cement")
        @NotBlank(message = "material name is required")
        @Size(min = 1, max = 100, message = "material name must be between 1 and 100 characters")
        String materialName,

        @Schema(description = "Unit of measure for the material.", example = "bags")
        @NotBlank(message = "unit is required")
        @Size(min = 1, max = 20, message = "unit must be between 1 and 20 characters")
        String unit,

        @Schema(description = "Id of the employee creating this material.", example = "5")
        @NotNull(message = "created by employee id is required")
        Long createdBy,

        @Schema(description = "Free-text description of the material.", example = "OPC 53 Grade cement, 50 kg bags")
        String description,

        @Schema(description = "HSN code for the material, used on GST invoices.", example = "2523")
        String hsn,

        @Schema(description = "Applicable GST percentage for the material, used on invoices.", example = "18.00")
        BigDecimal gstRate,

        @Schema(description = "Opening stock quantity to record when the material is created. Requires "
                + "projectId and storageLocationId to also be set.", example = "500")
        Double openingStock,

        @Schema(description = "Id of the project the opening stock is recorded against.", example = "3")
        Long projectId,

        @Schema(description = "Id of the storage location the opening stock is recorded at.", example = "2")
        Long storageLocationId,

        @Schema(description = "Minimum order quantity from the supplier.", example = "100")
        Double moq,

        @Schema(description = "Minimum stock level before the material is considered low.", example = "200")
        Double minStock,

        @Schema(description = "Maximum stock level to hold at any storage location.", example = "2000")
        Double maxStock,

        @Schema(description = "Safety stock buffer kept in reserve below the minimum stock level.", example = "50")
        Double safetyStock,

        @Schema(description = "Stock level at which a reorder should be triggered.", example = "300")
        Double reorderLevel,

        @Schema(description = "Lead time consumption: quantity expected to be consumed over the "
                + "supplier's lead time. The planning input the stock levels are derived from.",
                example = "250")
        Double ltc,

        @Schema(description = "Cost per unit of the material.", example = "410.50")
        BigDecimal unitCost
) {
}
