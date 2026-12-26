package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** A short-lived presigned read, issued only after the document was found in the caller's tenant. */
@Schema(description = "A temporary download link and how long it lasts.")
public record DownloadUrlDto(String url, long expiresInSeconds) {
}
