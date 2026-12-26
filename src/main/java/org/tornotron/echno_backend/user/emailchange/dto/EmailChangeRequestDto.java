package org.tornotron.echno_backend.user.emailchange.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.user.emailchange.EmailChangeStatus;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "A request to change the address a person signs in with, and where it stands.")
public record EmailChangeRequestDto(
        @Schema(description = "Request id.")
        UUID id,
        @Schema(description = "User whose address changes.")
        Long userId,
        @Schema(description = "The person who asked.", nullable = true)
        String userName,
        @Schema(description = "The address they signed in with when they asked.", nullable = true)
        String currentEmail,
        @Schema(description = "Address asked for.")
        String newEmail,
        @Schema(description = "PENDING until a System Admin decides. APPROVED while the sign-in provider is being "
                + "changed, then APPLIED. FAILED when the provider refused the address.")
        EmailChangeStatus status,
        @Schema(description = "UTC instant of the request.")
        Instant requestedAt,
        @Schema(description = "User id of who decided, or null.", nullable = true)
        Long decidedByUserId,
        @Schema(description = "Who decided, or null.", nullable = true)
        String decidedByName,
        @Schema(description = "UTC instant approved or refused, or null.", nullable = true)
        Instant decidedAt,
        @Schema(description = "Why it was refused, or null.", nullable = true)
        String rejectionReason,
        @Schema(description = "UTC instant the new address took effect, or null.", nullable = true)
        Instant appliedAt,
        @Schema(description = "Why the change could not be made at the sign-in provider.", nullable = true)
        String failureReason) {
}
