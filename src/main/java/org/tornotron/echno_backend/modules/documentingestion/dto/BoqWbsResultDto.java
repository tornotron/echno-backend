package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

@Schema(description = "What building a WBS from a package's BOQ sections did: the elements it made, those already "
        + "there from an earlier build, and the rows it counted.")
public record BoqWbsResultDto(
        @Schema(description = "The project the WBS was built in") Long projectId,
        @Schema(description = "Elements made by this call") int created,
        @Schema(description = "Elements already there with the same code; their budget is left as it is") int kept,
        @Schema(description = "Accepted or applied BOQ rows counted into a budget") int rowsCounted,
        @Schema(description = "Rows counted with no amount and no quantity times rate, so they add nothing") int rowsWithoutAmount,
        @Schema(description = "Each element, sheets first and their sections under them") List<BoqWbsElement> elements) {

    @Schema(description = "One WBS element built from a BOQ sheet or section.")
    public record BoqWbsElement(
            @Schema(description = "The element's id in the project's WBS") Long id,
            @Schema(description = "WBS code given.", example = "BOQ-1.2") String wbsCode,
            @Schema(description = "Element title.")
            String title,
            @Schema(description = "Sum of the counted rows' amounts; for a sheet, of its sections") BigDecimal budgetedCost,
            @Schema(description = "Rows counted into this element") int rows,
            @Schema(description = "CREATED by this call, or KEPT from an earlier one") String outcome,
            @Schema(description = "The sheet element this section sits under", nullable = true) Long parentId) {
    }
}
