package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

@Schema(description = "What a confirm did with one listed person.")
public record BulkInvitationResultRowDto(
        @Schema(description = "The row's number in the sheet.", example = "2")
        int rowNumber,
        @Schema(description = "The address, trimmed and in lower case. Absent when the row had none.", nullable = true,
                example = "ravi.kumar@example.com")
        String email,
        @Schema(description = "SENT, ALREADY_MEMBER, ALREADY_INVITED or FAILED.")
        BulkInvitationOutcome outcome,
        @Schema(description = "The invitation recorded for a SENT row; absent otherwise.", nullable = true)
        UUID invitationId,
        @Schema(description = "Why the row was skipped or failed. Empty for a SENT row.")
        List<String> errors) {
}
