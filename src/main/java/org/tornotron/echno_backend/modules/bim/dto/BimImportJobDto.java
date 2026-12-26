package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.bim.BimImportJobStatus;

@Schema(description = "A worker job for one model version.")
public record BimImportJobDto(
        @Schema(description = "Job id.")
        UUID id,
        @Schema(description = "Id of the BIM model.")
        UUID modelId,
        @Schema(description = "Model version imported.")
        UUID versionId,
        @Schema(description = "QUEUED, RUNNING, DONE or FAILED.")
        BimImportJobStatus status,
        @Schema(description = "Attempts started.")
        int attempt,
        @Schema(description = "Attempts before giving up.")
        int maxAttempts,
        @Schema(description = "Worker that took the job, or null.")
        String workerId,
        @Schema(description = "Version of that worker.")
        String workerVersion,
        @Schema(description = "Elements imported, once done.")
        Integer elementCount,
        @Schema(description = "Storeys found, once done.")
        Integer storeyCount,
        @Schema(description = "Why it failed, or null.")
        String error,
        @Schema(description = "UTC time queued.")
        LocalDateTime queuedAt,
        @Schema(description = "UTC time started, or null.")
        LocalDateTime startedAt,
        @Schema(description = "UTC time finished, or null.")
        LocalDateTime finishedAt,
        @Schema(description = "UTC time the results were taken in, or null.")
        LocalDateTime ingestedAt
) {}
