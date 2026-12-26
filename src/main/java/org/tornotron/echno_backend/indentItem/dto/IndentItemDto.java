package org.tornotron.echno_backend.indentItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.tornotron.echno_backend.material.dto.MaterialDto;

@Data
@Schema(description = "A material line of an indent.")
public class IndentItemDto {
    @Schema(description = "Indent line id.")
    private Long id;
    @Schema(description = "The material wanted.")
    private MaterialDto material;
    @Schema(description = "Extra specification of the material.")
    private String additionalSpecifications;
    @Schema(description = "Quantity requested.")
    private Integer requestedQuantity;
    @Schema(description = "Quantity ordered so far.")
    private Integer orderedQuantity;
    @Schema(description = "Free-text remarks.")
    private String remarks;
    @Schema(description = "Whether a purchase order covers the line.")
    private Boolean convertedToPurchaseOrder;
    @Schema(description = "Number of that purchase order, or null.")
    private String linkedPurchaseOrderNumber;
}
