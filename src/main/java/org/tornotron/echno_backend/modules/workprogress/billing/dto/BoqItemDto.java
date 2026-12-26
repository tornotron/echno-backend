package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "One line of a contract's bill of quantities, with what has been certified against it so far.")
public record BoqItemDto(
        @Schema(description = "BOQ item id.")
        UUID id,
        @Schema(description = "Id of the contract.")
        Long subContractId,
        @Schema(description = "Item code.")
        String itemCode,
        @Schema(description = "Item description.")
        String description,
        @Schema(description = "Unit of measure.")
        String unit,
        @Schema(description = "Quantity in the contract, in the item's unit.")
        BigDecimal contractQuantity,
        @Schema(description = "Rate per unit, in rupees.")
        BigDecimal rate,
        @Schema(description = "Contract quantity times rate, in rupees.")
        BigDecimal amount,
        @Schema(description = "Linked schedule activity, or null.", nullable = true)
        Long wbsElementId,
        @Schema(description = "wbsCode of the linked schedule activity.", nullable = true)
        String wbsCode,
        @Schema(description = "Display position; lower comes first.")
        int sortOrder,
        @Schema(description = "Quantity accepted on certified and approved bills so far.")
        BigDecimal certifiedQuantity,
        @Schema(description = "Whether a bill uses the item, which stops it being deleted.")
        boolean inUse
) {}
