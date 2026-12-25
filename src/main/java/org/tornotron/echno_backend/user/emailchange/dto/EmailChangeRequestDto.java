package org.tornotron.echno_backend.user.emailchange.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.user.emailchange.EmailChangeStatus;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "A request to change the address a person signs in with, and where it stands.")
public record EmailChangeRequestDto(
        UUID id,
        Long userId,
        @Schema(description = "The person who asked.", nullable = true)
        String userName,
        @Schema(description = "The address they signed in with when they asked.", nullable = true)
        String currentEmail,
        String newEmail,
        @Schema(description = "PENDING until a System Admin decides. APPROVED while the sign-in provider is being "
                + "changed, then APPLIED. FAILED when the provider refused the address.")
        EmailChangeStatus status,
        Instant requestedAt,
        @Schema(nullable = true)
        Long decidedByUserId,
        @Schema(nullable = true)
        String decidedByName,
        @Schema(nullable = true)
        Instant decidedAt,
        @Schema(nullable = true)
        String rejectionReason,
        @Schema(nullable = true)
        Instant appliedAt,
        @Schema(description = "Why the change could not be made at the sign-in provider.", nullable = true)
        String failureReason) {
}
