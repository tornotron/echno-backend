package org.tornotron.echno_backend.modules.documentingestion.domain;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * One row of the top of a sheet, as shown on the column-mapping screen, so a person can see which
 * column is which before any row is read.
 */
@Schema(description = "One sheet row as shown when mapping BOQ columns.")
public record BoqPreviewRow(int row, boolean hidden, List<PreviewCell> cells) {

    public BoqPreviewRow {
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    /** A cell's column number, reference and shown text, cut to a readable length. */
    @Schema(description = "A cell of a previewed row: column, reference and shown text.")
    public record PreviewCell(int col, String ref, String text) {
    }
}
