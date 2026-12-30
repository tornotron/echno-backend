package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "One confirmed bulk invitation list: who sent it, when, from which file, and how its rows went.")
public record BulkInvitationImportDto(
        @Schema(description = "Id of the record.", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "When the list was confirmed.", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant uploadedAt,
        @Schema(description = "User id of the sender. Absent once that account is deleted.", nullable = true)
        Long uploadedByUserId,
        @Schema(description = "Name of the sender, or their email when no name is recorded. Absent once that account "
                + "is deleted.", nullable = true)
        String uploadedByName,
        @Schema(description = "Name of the uploaded file, as the client sent it. Absent when none was sent.",
                nullable = true, example = "site-team.xlsx")
        String fileName,
        @Schema(description = "Rows in the list.", example = "45", requiredMode = Schema.RequiredMode.REQUIRED)
        int totalRows,
        @Schema(description = "Rows whose invitation was recorded and whose email is queued.", example = "42",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int sentCount,
        @Schema(description = "Rows that failed.", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        int failedCount,
        @Schema(description = "Rows skipped: already an employee here, or already invited.", example = "2",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int skippedCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        BulkInvitationImportStatus status) {
}
