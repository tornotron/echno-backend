package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.ParseJob;
import org.tornotron.echno_backend.modules.documentingestion.domain.ParseJobStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.ParseJobType;

@Schema(description = "One attempt at reading a file.")
public record ParseJobDto(@Schema(description = "Job id.") UUID id, @Schema(description = "UNPACK or PARSE.") ParseJobType jobType, @Schema(description = "State of the job.") ParseJobStatus status, @Schema(description = "Attempts started.") int attempt, @Schema(description = "Attempts before giving up.") int maxAttempts,
                          @Schema(description = "Why it failed, or null.")
                          String error, @Schema(description = "UTC time queued.") LocalDateTime queuedAt, @Schema(description = "UTC time started, or null.") LocalDateTime startedAt, @Schema(description = "UTC time finished, or null.") LocalDateTime finishedAt) {

    public static ParseJobDto of(ParseJob j) {
        return new ParseJobDto(j.getId(), j.getJobType(), j.getStatus(), j.getAttempt(), j.getMaxAttempts(),
                j.getError(), j.getQueuedAt(), j.getStartedAt(), j.getFinishedAt());
    }
}
