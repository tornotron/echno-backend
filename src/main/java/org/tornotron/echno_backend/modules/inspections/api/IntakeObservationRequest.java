package org.tornotron.echno_backend.modules.inspections.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.DefectSeverity;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Schema(description = "A finding posted by a machine producer: a fleet's drone or robot, a fixed camera, "
        + "or a model. Lands in the pending queue for a person to review. externalRef is the producer's "
        + "own id for the finding and makes the call idempotent per organisation.")
public record IntakeObservationRequest(
        @Schema(description = "Id of the project.")
        @NotNull Long projectId,
        @Schema(description = "Producer's own id for the finding; repeats are idempotent per organisation.")
        @NotBlank @Size(max = 200) String externalRef,
        @Schema(description = "AI, DRONE, ROBOT or FIXED_CAMERA. HUMAN is refused: people record "
                + "through the web endpoint.")
        @NotNull ObservationSource source,
        @Schema(description = "The device or integration that produced it, named by the producer. The "
                + "calling service account identifies the fleet; this identifies the unit.")
        @NotBlank @Size(max = 100) String sourceDeviceId,
        @Schema(description = "Producer's id of the mission or flight, or null.")
        @Size(max = 100) String missionRef,
        @Schema(description = "Pointer into the robot data layer's capture record.", nullable = true)
        @Size(max = 200) String captureRef,
        @Schema(description = "Site structure node, when the tree has one for the place. Otherwise "
                + "locationNote.", nullable = true)
        UUID spatialNodeId,
        @Schema(description = "Free-text place, when there is no site node.")
        @Size(max = 300) String locationNote,
        @Schema(description = "When it was seen, UTC without offset.")
        @NotNull LocalDateTime observedAt,
        @Schema(description = "Short title.")
        @NotBlank @Size(max = 200) String title,
        @Schema(description = "Free-text description.")
        @Size(max = 4000) String description,
        @Schema(description = "Producer's category label, free text.")
        @Size(max = 200) String category,
        @Schema(description = "Severity proposed by the producer; a reviewer decides.")
        DefectSeverity suggestedSeverity,
        @Schema(description = "Model that made the detection, or null.")
        @Size(max = 100) String modelName,
        @Schema(description = "Version of that model, or null.")
        @Size(max = 50) String modelVersion,
        @Schema(description = "Model confidence in [0, 1].", nullable = true)
        @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal confidence,
        @Schema(description = "Pointers to captures (frame index, point-cloud id, crop bounds), in the producer's "
                + "own shape, up to 20 entries and 8 KB of JSON. An entry with an attachmentId is held to the same "
                + "rule as a region's image.", nullable = true)
        @Size(max = 20) List<Map<String, Object>> evidenceRefs,
        @Schema(description = "Where the finding is on the images it was seen in: one region per detection is "
                + "the expected shape, up to 20. Each attachment must be this producer's own upload for the project "
                + "or inspection or observation evidence of the project.", nullable = true)
        @Valid @Size(max = 20) List<ObservationRegionRequest> regions,
        @Schema(description = "The inspection the finding was made on, in the same project, when there is one. "
                + "When spatialNodeId is not given the observation takes the inspection's node.", nullable = true)
        UUID inspectionId
) {

    /** A finding tied to no inspection. */
    public IntakeObservationRequest(Long projectId, String externalRef, ObservationSource source, String sourceDeviceId,
                                    String missionRef, String captureRef, UUID spatialNodeId, String locationNote,
                                    LocalDateTime observedAt, String title, String description, String category,
                                    DefectSeverity suggestedSeverity, String modelName, String modelVersion,
                                    BigDecimal confidence, List<Map<String, Object>> evidenceRefs,
                                    List<ObservationRegionRequest> regions) {
        this(projectId, externalRef, source, sourceDeviceId, missionRef, captureRef, spatialNodeId, locationNote,
                observedAt, title, description, category, suggestedSeverity, modelName, modelVersion, confidence,
                evidenceRefs, regions, null);
    }
}
