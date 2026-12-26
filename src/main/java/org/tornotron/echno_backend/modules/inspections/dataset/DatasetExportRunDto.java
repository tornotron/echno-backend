package org.tornotron.echno_backend.modules.inspections.dataset;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.UUID;

/** One export run as the admin screen reads it. */
@Schema(description = "A consented evidence export run for the current organization")
public record DatasetExportRunDto(
        @Schema(description = "Run id.")
        UUID id,
        @Schema(description = "Id of the owning organisation.")
        Long organizationId,
        @Schema(description = "The export/<runKey>/ segment in the dataset bucket") String runKey,
        @Schema(description = "State of the run.")
        DatasetExportRunStatus status,
        @Schema(description = "Who or what started the run.")
        String triggeredBy,
        @Schema(description = "Evidence items exported.")
        int exportedCount,
        @Schema(description = "Items left out.")
        int skippedCount,
        @Schema(description = "Items that failed.")
        int failedCount,
        @Schema(description = "Key of manifest.jsonl in the dataset bucket, once written") String manifestKey,
        @Schema(description = "Why the run failed, or null.")
        String errorMessage,
        @Schema(description = "UTC time the run started.")
        LocalDateTime startedAt,
        @Schema(description = "UTC time the run ended, or null.")
        LocalDateTime finishedAt) {

    static DatasetExportRunDto from(DatasetExportRun run) {
        return new DatasetExportRunDto(run.getId(), run.getOrganization().getId(), run.getRunKey(),
                run.getStatus(), run.getTriggeredBy(), run.getExportedCount(), run.getSkippedCount(),
                run.getFailedCount(), run.getManifestKey(), run.getErrorMessage(), run.getStartedAt(),
                run.getFinishedAt());
    }
}
