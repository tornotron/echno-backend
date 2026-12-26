package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.DocumentFileType;
import org.tornotron.echno_backend.modules.documentingestion.domain.DocumentStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.IngestDocument;

/** A file in a package, with its latest parse job if it has one. */
@Schema(description = "A file of an ingestion package and the state of its reading.")
public record DocumentDto(@Schema(description = "Document id.") UUID id, @Schema(description = "Id of the package.") UUID packageId, @Schema(description = "Archive it was unpacked from, or null.") UUID parentDocumentId, @Schema(description = "File name as uploaded.") String fileName, @Schema(description = "Detected file format.") DocumentFileType fileType,
                          @Schema(description = "File size in bytes.")
                          long sizeBytes, @Schema(description = "AWAITING_UPLOAD, QUEUED, PARSED, FAILED or STORED_ONLY.") DocumentStatus status, @Schema(description = "Why reading failed, or null.") String error, @Schema(description = "SHA-256 of the file, hex.") String sha256, @Schema(description = "Pages, for a paged file.") Integer pageCount,
                          @Schema(description = "Sheets, for a spreadsheet.")
                          Integer sheetCount, @Schema(description = "Rows, for a spreadsheet.") Integer rowCount, @Schema(description = "Pages read by OCR.") Integer pagesOcr, @Schema(description = "Pages that could not be read.") Integer pagesFailed, @Schema(description = "Document class, or null until classified.") String docClass,
                          @Schema(description = "Revision mark, or null.")
                          String revisionLabel, @Schema(description = "Earlier revision it replaces, or null.") UUID supersedesDocumentId, @Schema(description = "UTC time the record was created.") LocalDateTime createdAt,
                          @Schema(description = "Most recent reading attempt, or null.")
                          ParseJobDto latestJob) {

    public static DocumentDto of(IngestDocument d, ParseJobDto latestJob) {
        return new DocumentDto(d.getId(), d.getPackageId(), d.getParentDocumentId(), d.getFileName(), d.getFileType(),
                d.getSizeBytes(), d.getStatus(), d.getError(), d.getSha256(), d.getPageCount(), d.getSheetCount(),
                d.getRowCount(), d.getPagesOcr(), d.getPagesFailed(), d.getDocClass(), d.getRevisionLabel(),
                d.getSupersedesDocumentId(), d.getCreatedAt(), latestJob);
    }
}
