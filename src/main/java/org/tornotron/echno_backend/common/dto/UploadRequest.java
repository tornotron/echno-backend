package org.tornotron.echno_backend.common.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A client's declaration of a file it intends to upload directly to storage.
 *
 * <p>The server presigns a URL for it and checks it against existing
 * attachments, without the file ever passing through the application.
 *
 * @param filename    the original name, used for the storage key and dedup
 * @param contentType the type the upload will declare; it is signed, so the
 *                    client must send exactly this on the PUT
 * @param fileSize    declared size in bytes, used for duplicate detection
 */
@Schema(description = "A file the caller wants to upload.")
public record UploadRequest(
        @Schema(description = "File name as uploaded.")
        String filename,
        @Schema(description = "MIME type the PUT will send; it is signed.")
        String contentType,
        @Schema(description = "File size in bytes.")
        Long fileSize
) {
}
