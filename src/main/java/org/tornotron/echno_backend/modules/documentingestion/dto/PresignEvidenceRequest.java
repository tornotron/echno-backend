package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.documentingestion.domain.EvidenceSection;

@Schema(description = "Declares an evidence file about to be uploaded to the company profile: PDF, JPG, PNG, WEBP, "
        + "XLSX, XLS or DOCX.")
public record PresignEvidenceRequest(
        @Schema(description = "Profile section the file supports.")
        @NotNull EvidenceSection section,
        @Schema(description = "Caption for the evidence file, or null.")
        @Size(max = 300) String label,
        @Schema(description = "File name as uploaded.")
        @NotBlank @Size(max = 300) String fileName,
        @Schema(description = "MIME type of the file.")
        @Size(max = 100) String contentType,
        @Schema(description = "File size in bytes.")
        @NotNull @Positive Long fileSize
) {}
