package org.tornotron.echno_backend.indentItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import lombok.Data;

@Data
@Schema(description = "Changes to an indent line.")
public class IndentItemUpdateDto {

    @Schema(description = "Id of the material.")
    private Long materialId;

    @Schema(description = "Extra specification of the material wanted.")
    private String additionalSpecifications;

    @Schema(description = "Quantity requested, in the material's unit.")
    @Positive(message = "Requested quantity must be positive")
    private Integer requestedQuantity;

    @Schema(description = "Quantity ordered so far, in the material's unit.")
    private Integer orderedQuantity;

    @Schema(description = "Free-text remarks.")
    private String remarks;
}
