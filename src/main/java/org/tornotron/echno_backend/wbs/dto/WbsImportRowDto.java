package org.tornotron.echno_backend.wbs.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.wbs.enums.WbsImportAction;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "One row of an imported WBS sheet as it was read, what importing it would do, and any problems in it.")
public record WbsImportRowDto(
        @Schema(description = "Row number in the sheet, counting from 1 as Excel does.", example = "4")
        int rowNumber,
        @Schema(description = "WBS code from the sheet.", example = "1.1.1", nullable = true)
        String wbsCode,
        @Schema(description = "Level from the sheet, where 1 is a top-level element.", example = "3", nullable = true)
        Integer level,
        @Schema(description = "Element name from the sheet.", example = "Appoint building designer and structural engineer", nullable = true)
        String title,
        @Schema(description = "Package from the sheet, such as OC or P1.", example = "OC", nullable = true)
        String workPackage,
        @Schema(description = "Done by from the sheet.", example = "Owner", nullable = true)
        String doneBy,
        @Schema(description = "Schedule ID from the sheet.", example = "A010", nullable = true)
        String scheduleId,
        @Schema(description = "Budget from the sheet, in the project's currency.", example = "147960.00", nullable = true)
        BigDecimal budgetedCost,
        @Schema(description = "WBS code of the parent the row goes under, taken from its own code; null for a top-level row.", example = "1.1", nullable = true)
        String parentWbsCode,
        @Schema(description = "What importing the row does. Not applied while the sheet has any error.", example = "CREATE")
        WbsImportAction action,
        @Schema(description = "Problems that stop the sheet from being imported until they are fixed.")
        List<String> errors,
        @Schema(description = "Notes that do not stop the import.")
        List<String> warnings
) {}
