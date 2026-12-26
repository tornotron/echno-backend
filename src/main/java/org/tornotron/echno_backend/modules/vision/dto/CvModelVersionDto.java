package org.tornotron.echno_backend.modules.vision.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.tornotron.echno_backend.modules.vision.domain.CvModelVersionStatus;

@Schema(description = "One trained version of a model family.")
public record CvModelVersionDto(
        @Schema(description = "Version id.")
        UUID id,
        @Schema(description = "Key of the model family.")
        String modelKey,
        @Schema(description = "Semantic version.")
        String version,
        @Schema(description = "Lifecycle state of the version.")
        CvModelVersionStatus status,
        @Schema(description = "Classes the model reports.")
        List<CvModelClassDto> classes,
        @Schema(description = "SPDX licence id of the weights.")
        String licence,
        @Schema(description = "Weights training started from.")
        String baseWeights,
        @Schema(description = "s3:// location of the weights.")
        String weightsUri,
        @Schema(description = "SHA-256 of the weights file, hex.")
        String weightsSha256,
        @Schema(description = "Inference runtime.")
        String runtime,
        @Schema(description = "Model input edge length in pixels.")
        int inputSize,
        @Schema(description = "Dataset release trained on, or null.", nullable = true) String trainingRelease,
        @Schema(description = "Where the training run record is, or null.", nullable = true) String trainingRunUri,
        @Schema(description = "Metrics from the training run, or null.", nullable = true) Map<String, Object> metrics,
        @Schema(description = "Where the evaluation report is, or null.", nullable = true) String evalReportUri,
        @Schema(description = "User who registered it; null for a service account with no user row.", nullable = true)
        Long registeredById,
        @Schema(description = "UTC time activated, or null.", nullable = true) LocalDateTime activatedAt,
        @Schema(description = "UTC time retired, or null.", nullable = true) LocalDateTime retiredAt,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt
) {}
