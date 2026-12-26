package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeJoinOrgDto;
import org.tornotron.echno_backend.invitation.InvitationStage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "An invitation to join the organization, and where it stands.")
public record InvitationDto(
        @Schema(description = "Invitation id.")
        UUID id,
        @Schema(description = "Address invited.")
        String email,
        @Schema(description = "PENDING until accepted, revoked or expired. ACCEPTED_BY_ANOTHER_ADDRESS means the "
                + "provider let a different address accept, so nobody was added.")
        InvitationStage status,
        @Schema(description = "When the link stops working. Resending keeps it; resending an expired invitation "
                + "sends a new link with a new expiry.")
        Instant expiresAt,
        @Schema(description = "When the provider sent the link. Absent while it waits to be sent.", nullable = true)
        Instant sentAt,
        @Schema(description = "UTC instant accepted, or null.", nullable = true)
        Instant acceptedAt,
        @Schema(description = "UTC instant revoked, or null.", nullable = true)
        Instant revokedAt,
        @Schema(description = "UTC instant invited.")
        Instant createdAt,
        @Schema(description = "The Echno user who sent it. Absent for one the system created.", nullable = true)
        Long invitedByUserId,
        @Schema(description = "Roles the invitee will get.")
        List<InvitationRoleDto> roles,
        @Schema(description = "Employee record created for the invitee.")
        EmployeeJoinOrgDto employee,
        @Schema(description = "Where Echno's own email for the current link stands: PENDING, SENT, FAILED or SKIPPED "
                + "(the link expired or was withdrawn before it went). Absent when the identity provider sends the "
                + "email itself, or before the request to send it has been read.", nullable = true,
                allowableValues = {"PENDING", "SENT", "FAILED", "SKIPPED"})
        String emailDelivery,
        @Schema(description = "Why the email failed or was skipped, or the reason the last attempt failed while it "
                + "is still being tried.", nullable = true)
        String emailDeliveryError) {
}
