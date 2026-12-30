package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "The outcome of inviting a list of people, row by row.")
public record BulkInvitationResultDto(
        @Schema(description = "Every row sent, in the order given.")
        List<BulkInvitationResultRowDto> rows,
        @Schema(description = "Rows whose invitation was recorded and whose email is queued.", example = "42")
        int sentCount,
        @Schema(description = "Rows skipped: already an employee here, or already invited.", example = "1")
        int skippedCount,
        @Schema(description = "Rows that failed.", example = "0")
        int failedCount) {
}
