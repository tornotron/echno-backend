package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.CompanyEvidence;
import org.tornotron.echno_backend.modules.documentingestion.domain.EvidenceSection;

@Schema(description = "An evidence file of the company profile, such as a turnover certificate or a completion "
        + "certificate. Shown in the compliance matrix beside the rows of its section once uploaded.")
public record CompanyEvidenceDto(
        @Schema(description = "Evidence id.")
        UUID id,
        @Schema(description = "Profile section it supports.")
        EvidenceSection section,
        @Schema(description = "Caption, or null.", nullable = true, example = "Auditor's turnover certificate 2025-26")
        String label,
        @Schema(description = "File name as uploaded.")
        String fileName,
        @Schema(description = "MIME type of the file.")
        String contentType,
        @Schema(description = "File size in bytes.")
        Long sizeBytes,
        @Schema(description = "False until the upload is registered.")
        boolean uploaded,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt) {

    public static CompanyEvidenceDto of(CompanyEvidence e) {
        return new CompanyEvidenceDto(e.getId(), e.getSection(), e.getLabel(), e.getFileName(), e.getContentType(),
                e.getSizeBytes(), e.isUploaded(), e.getCreatedAt());
    }
}
