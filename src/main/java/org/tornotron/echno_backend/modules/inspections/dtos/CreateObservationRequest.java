package org.tornotron.echno_backend.modules.inspections.dtos;

import org.tornotron.echno_backend.modules.inspections.api.ObservationRegionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.DefectSeverity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "A finding recorded by the signed-in inspector. The creator's act is the "
        + "decision: the observation is created accepted, with the caller as reporter and reviewer.")
public record CreateObservationRequest(
        @Schema(description = "Id of the project.")
        @NotNull Long projectId,
        @Schema(description = "Inspection to file it under, when there is one.", nullable = true)
        UUID inspectionId,
        @Schema(description = "Site structure node. Optional; locationNote is the free-text fallback.",
                nullable = true)
        UUID spatialNodeId,
        @Schema(description = "Free-text place, when there is no site node.")
        @Size(max = 300) String locationNote,
        @Schema(description = "When it was seen. Defaults to now.", nullable = true)
        LocalDateTime observedAt,
        @Schema(description = "Short title.")
        @NotBlank @Size(max = 200) String title,
        @Schema(description = "Free-text description.")
        @Size(max = 4000) String description,
        @Schema(description = "Category label, free text.")
        @Size(max = 200) String category,
        @Schema(description = "Severity judged by the inspector.")
        DefectSeverity suggestedSeverity,
        @Schema(description = "Ids of attachments already in the Echno store to cite as evidence; "
                + "each becomes an {attachmentId} entry in evidenceRefs.", nullable = true)
        List<Long> evidenceAttachmentIds,
        @Schema(description = "Regions the inspector drew, up to 20. Stored with origin HUMAN and no score.",
                nullable = true)
        @Valid @Size(max = 20) List<ObservationRegionRequest> regions
) {}
