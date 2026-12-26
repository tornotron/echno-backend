package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.tornotron.echno_backend.common.dto.PresignedUpload;

/** Where to PUT the file, and the document to register once it is there. */
@Schema(description = "Where to upload a new file and the key to register it with.")
public record DocumentUploadDto(@Schema(description = "Id to register after uploading.") UUID documentId, @Schema(description = "Presigned upload target.") PresignedUpload upload) {
}
