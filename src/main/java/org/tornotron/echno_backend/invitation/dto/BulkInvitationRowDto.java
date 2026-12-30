package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

@Schema(description = "One person to invite, as the preview returned them. Each row is checked again when the list is "
        + "confirmed, by the same rules, so a row with a problem fails on its own and the others still go.")
public record BulkInvitationRowDto(
        @Schema(description = "The row's number in the sheet, echoed in the result.", example = "2",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @Min(value = 1, message = "rowNumber must be 1 or more")
        int rowNumber,
        @Schema(description = "Full name. Required; up to 100 characters.", example = "Ravi Kumar", nullable = true)
        @Size(max = 500, message = "name must be at most 500 characters")
        String name,
        @Schema(description = "The address the link goes to. Required.", example = "ravi.kumar@example.com", nullable = true)
        @Size(max = 500, message = "email must be at most 500 characters")
        String email,
        @Schema(description = "Job title, 3 to 50 characters. Optional.", example = "Site Engineer", nullable = true)
        @Size(max = 500, message = "designation must be at most 500 characters")
        String designation,
        @Schema(description = "Phone number: 7 to 15 digits, optionally after a +. Optional.", example = "+919847012345",
                nullable = true)
        @Size(max = 100, message = "phone must be at most 100 characters")
        String phone) {
}
