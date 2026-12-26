package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.tornotron.echno_backend.common.dto.PresignedUpload;

/** Where to PUT the evidence file, and the evidence to register once it is there. */
@Schema(description = "Where to upload an evidence file and the key to register it with.")
public record EvidenceUploadDto(@Schema(description = "Id to register after uploading.") UUID evidenceId, @Schema(description = "Presigned upload target.") PresignedUpload upload) {
}
