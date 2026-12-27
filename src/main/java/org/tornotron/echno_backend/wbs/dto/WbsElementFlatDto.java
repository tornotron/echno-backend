package org.tornotron.echno_backend.wbs.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.wbs.enums.WbsStatus;

import java.math.BigDecimal;

@Schema(description = "Terse view of a WBS element for flat listings, without the nested children or resolved parent/creator carried by WbsElementDto.")
public record WbsElementFlatDto(
        @Schema(description = "Unique id of the WBS element.", example = "42")
        Long id,

        @Schema(description = "Project-unique code identifying this element's position in the WBS hierarchy.", example = "1.2.3")
        String wbsCode,

        @Schema(description = "Name of the WBS element.", example = "RCC Column Casting - Block A")
        String title,

        @Schema(description = "Depth of this element in the WBS tree, with 0 for a root element.", example = "2")
        Integer level,

        @Schema(description = "Display order among sibling elements.", example = "1")
        Integer sortOrder,

        @Schema(description = "Current status of the element.", example = "IN_PROGRESS")
        WbsStatus status,

        @Schema(description = "Budgeted cost for this element, in the project's base currency.", example = "850000.00")
        BigDecimal budgetedCost,

        @Schema(description = "Actual cost incurred for this element.", example = "612340.50")
        BigDecimal actualCost,

        @Schema(description = "Completion percentage, from 0 to 100.", example = "62.5")
        Double progress,

        @Schema(description = "Whether this element has no children.", example = "true")
        Boolean isLeaf,

        @Schema(description = "Id of the parent WBS element, or null for a root element.", example = "12", nullable = true)
        Long parentId
) {
}
