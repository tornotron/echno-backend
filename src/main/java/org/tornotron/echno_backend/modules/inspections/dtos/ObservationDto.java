package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.DefectSeverity;
import org.tornotron.echno_backend.modules.inspections.ObservationOutcomeKind;
import org.tornotron.echno_backend.modules.inspections.ObservationRejectReason;
import org.tornotron.echno_backend.modules.inspections.ObservationReviewStatus;
import org.tornotron.echno_backend.modules.inspections.api.ObservationSource;
import org.tornotron.echno_backend.project.spatial.dto.SpatialPathSegment;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Schema(description = "A finding on site as recorded by a person, a model or a device, with its "
        + "review decision and the record it produced.")
public record ObservationDto(
        @Schema(description = "Observation id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Inspection the observation belongs to. Null for a finding recorded "
                + "before any inspection existed for it.", nullable = true)
        UUID inspectionId,
        @Schema(description = "Site structure node, or null where only the free-text location was given.",
                nullable = true)
        UUID spatialNodeId,
        @Schema(description = "Ordered ancestors down to spatialNodeId. Empty when spatialNodeId is null.")
        List<SpatialPathSegment> spatialPath,
        @Schema(description = "Free-text place, or null.", nullable = true) String locationNote,
        @Schema(description = "Who or what recorded it.")
        ObservationSource source,
        @Schema(description = "Producing device, or null.", nullable = true) String sourceDeviceId,
        @Schema(description = "Producer's mission id, or null.", nullable = true) String missionRef,
        @Schema(description = "Pointer to the capture record, or null.", nullable = true) String captureRef,
        @Schema(description = "The producer's own id for the finding; unique per organisation.", nullable = true)
        String externalRef,
        @Schema(description = "Model that made the detection, or null.", nullable = true) String modelName,
        @Schema(description = "Version of that model, or null.", nullable = true) String modelVersion,
        @Schema(description = "Model confidence in [0, 1]. Null for a human observation or a model that gives none.",
                nullable = true)
        BigDecimal confidence,
        @Schema(description = "When it was seen, UTC without offset.")
        LocalDateTime observedAt,
        @Schema(description = "Employee who saw it, for a human observation.", nullable = true)
        Long reportedById,
        @Schema(description = "Short title.")
        String title,
        @Schema(description = "Free-text description.", nullable = true) String description,
        @Schema(description = "Category label, or null.", nullable = true) String category,
        @Schema(description = "Severity proposed, or null.", nullable = true) DefectSeverity suggestedSeverity,
        @Schema(description = "Pointers to evidence, in the producer's own shape.", nullable = true)
        List<Map<String, Object>> evidenceRefs,
        @Schema(description = "Active regions in draw order; retired ones too when includeRetiredRegions is "
                + "set on the single read.")
        List<ObservationRegionDto> regions,
        @Schema(description = "Where it stands in review.")
        ObservationReviewStatus reviewStatus,
        @Schema(description = "Who reviewed it, or null.", nullable = true) Long reviewedById,
        @Schema(description = "UTC time of review, or null.", nullable = true) LocalDateTime reviewedAt,
        @Schema(description = "Reviewer's note, or null.", nullable = true) String reviewNote,
        @Schema(description = "One entry per field the reviewer changed: field, before, after. "
                + "Set only on a MODIFIED observation.", nullable = true)
        List<Map<String, Object>> reviewChanges,
        @Schema(description = "Why it was rejected. Set only on a REJECTED observation, and not always then.",
                nullable = true)
        ObservationRejectReason rejectReason,
        @Schema(description = "What it became on review.")
        ObservationOutcomeKind outcomeKind,
        @Schema(description = "Id of the check item, defect, NCR or inspection the observation "
                + "produced, according to outcomeKind. Null for NONE.", nullable = true)
        UUID outcomeRef,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt
) {
    public ObservationDto withSpatialPath(List<SpatialPathSegment> path) {
        return new ObservationDto(id, projectId, inspectionId, spatialNodeId, path, locationNote, source,
                sourceDeviceId, missionRef, captureRef, externalRef, modelName, modelVersion, confidence,
                observedAt, reportedById, title, description, category, suggestedSeverity, evidenceRefs,
                regions, reviewStatus, reviewedById, reviewedAt, reviewNote, reviewChanges, rejectReason,
                outcomeKind, outcomeRef, createdAt, updatedAt);
    }

    public ObservationDto withRegions(List<ObservationRegionDto> regionList) {
        return new ObservationDto(id, projectId, inspectionId, spatialNodeId, spatialPath, locationNote, source,
                sourceDeviceId, missionRef, captureRef, externalRef, modelName, modelVersion, confidence,
                observedAt, reportedById, title, description, category, suggestedSeverity, evidenceRefs,
                regionList, reviewStatus, reviewedById, reviewedAt, reviewNote, reviewChanges, rejectReason,
                outcomeKind, outcomeRef, createdAt, updatedAt);
    }
}
