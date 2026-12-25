package org.tornotron.echno_backend.wbs.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "The result of reading a WBS sheet: every row with what it would do, the problems found, "
        + "and whether it was imported. A sheet with any error is never partly imported.")
public record WbsImportPreviewDto(
        @Schema(description = "Name of the sheet the rows were read from; null when the file could not be read.", example = "WBS", nullable = true)
        String sheetName,
        @Schema(description = "The rows in sheet order.")
        List<WbsImportRowDto> rows,
        @Schema(description = "Problems with the file as a whole, such as a missing header row.")
        List<String> fileErrors,
        @Schema(description = "Rows that create an element.", example = "24")
        int createCount,
        @Schema(description = "Rows that change an existing element.", example = "3")
        int updateCount,
        @Schema(description = "Rows that match an existing element already.", example = "0")
        int unchangedCount,
        @Schema(description = "Rows with at least one error, plus one for each file problem.", example = "0")
        int errorCount,
        @Schema(description = "Whether the rows were written. Always false on a preview.", example = "false")
        boolean applied
) {}
