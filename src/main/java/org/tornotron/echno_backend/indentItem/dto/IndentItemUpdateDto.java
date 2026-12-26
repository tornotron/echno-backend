package org.tornotron.echno_backend.indentItem.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import lombok.Data;

@Data
@Schema(description = "Changes to an indent line.")
public class IndentItemUpdateDto {

    private Long materialId;

    private String additionalSpecifications;

    @Positive(message = "Requested quantity must be positive")
    private Integer requestedQuantity;

    private Integer orderedQuantity;

    private String remarks;
}
