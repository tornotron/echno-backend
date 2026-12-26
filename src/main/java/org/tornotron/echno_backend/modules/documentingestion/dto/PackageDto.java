package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.IngestPackage;
import org.tornotron.echno_backend.modules.documentingestion.domain.PackageStage;
import org.tornotron.echno_backend.modules.documentingestion.domain.PackageStatus;

@Schema(description = "A set of tender files read together.")
public record PackageDto(@Schema(description = "Package id.") UUID id, @Schema(description = "Package name.") String name, @Schema(description = "Project it fills, or null.") Long projectId, @Schema(description = "Contract it belongs to, or null.") Long subContractId, @Schema(description = "TENDER or AWARDED.") PackageStage stage,
                         @Schema(description = "OPEN or ARCHIVED.")
                         PackageStatus status, @Schema(description = "Files in the package.") long documentCount, @Schema(description = "UTC time the record was created.") LocalDateTime createdAt, @Schema(description = "Employee id of the creator.") Long createdBy) {

    public static PackageDto of(IngestPackage p, long documentCount) {
        return new PackageDto(p.getId(), p.getName(), p.getProjectId(), p.getSubContractId(), p.getStage(),
                p.getStatus(), documentCount, p.getCreatedAt(), p.getCreatedBy());
    }
}
