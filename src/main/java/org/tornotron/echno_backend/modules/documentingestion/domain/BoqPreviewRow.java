package org.tornotron.echno_backend.modules.documentingestion.domain;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * One row of the top of a sheet, as shown on the column-mapping screen, so a person can see which
 * column is which before any row is read.
 */
@Schema(description = "One sheet row as shown when mapping BOQ columns.")
public record BoqPreviewRow(@Schema(description = "Row number in the sheet.") int row, @Schema(description = "Whether the row is hidden in the workbook.") boolean hidden, @Schema(description = "Cells of the row.") List<PreviewCell> cells) {

    public BoqPreviewRow {
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    /** A cell's column number, reference and shown text, cut to a readable length. */
    @Schema(description = "A cell of a previewed row: column, reference and shown text.")
    public record PreviewCell(@Schema(description = "Column index.") int col, @Schema(description = "Cell reference, for example B7.") String ref, @Schema(description = "Shown text.") String text) {
    }
}
