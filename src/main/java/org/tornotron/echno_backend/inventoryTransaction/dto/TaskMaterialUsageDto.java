package org.tornotron.echno_backend.inventoryTransaction.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Material consumption rolled up for a single task: the materials used with their "
        + "quantity and cost, plus the task totals.")
public record TaskMaterialUsageDto(
        @Schema(description = "Task id.", example = "884")
        Long taskId,

        @Schema(description = "Task title.", example = "Second floor slab casting")
        String taskTitle,

        @Schema(description = "Per-material usage lines for this task.")
        List<MaterialUsageItem> materials,

        @Schema(description = "Total quantity consumed across all materials on this task.", example = "180.0")
        Double totalQuantityUsed,

        @Schema(description = "Total cost of material consumed on this task.", example = "71100.00")
        BigDecimal totalCost
) {
    @Schema(description = "Consumption of one material on the task, with quantity and cost.")
    public record MaterialUsageItem(
            @Schema(description = "Material id.", example = "310")
            Long materialId,
            @Schema(description = "Material name.", example = "Portland Cement 53 grade")
            String materialName,
            @Schema(description = "Unit of measure the quantity is expressed in.", example = "bag")
            String unit,
            @Schema(description = "Quantity of this material consumed on the task.", example = "45.0")
            Double totalQuantityUsed,
            @Schema(description = "Cost of this material consumed on the task.", example = "17775.00")
            BigDecimal totalCost
    ) {
    }
}
