package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.SourceRef;

/** Where a value came from: page and box, or sheet, row and cell, or paragraph, with the quote. */
@Schema(description = "Where a value came from in a document, with the quoted text.")
public record SourceRefDto(@Schema(description = "Reference id.") UUID id, @Schema(description = "Field of the value the reference supports.") String field, @Schema(description = "Id of the document.") UUID documentId, @Schema(description = "SHA-256 of the file as read.") String documentSha256, @Schema(description = "Page number, or null.") Integer page,
                           @Schema(description = "Region on the page, [x0, y0, x1, y1] as fractions with a top-left origin, or null.")
                           List<Double> box, @Schema(description = "Sheet name, or null.") String sheet, @Schema(description = "Spreadsheet row, or null.") Integer rowNumber, @Schema(description = "Spreadsheet cell reference, or null.") String cell, @Schema(description = "Paragraph number, or null.") Integer paragraph,
                           @Schema(description = "Quoted text.")
                           String quote, @Schema(description = "Whether the quote was found in the document text.") boolean quoteVerified) {

    public static SourceRefDto of(SourceRef s) {
        return new SourceRefDto(s.getId(), s.getField(), s.getDocumentId(), s.getDocumentSha256(), s.getPage(),
                s.getBox(), s.getSheet(), s.getRowNumber(), s.getCell(), s.getParagraph(), s.getQuote(),
                s.isQuoteVerified());
    }
}
