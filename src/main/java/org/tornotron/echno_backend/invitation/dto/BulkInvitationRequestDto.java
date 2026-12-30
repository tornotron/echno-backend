package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

@Schema(description = "The people to invite from a previewed list, with the role and reporting manager they all get.")
public record BulkInvitationRequestDto(
        @Schema(description = "One role every person gets across the organization on acceptance, checked as an assignment "
                + "by the caller would be. Absent for Employee: the person then holds only what every employee holds.",
                nullable = true)
        UUID roleId,
        @Schema(description = "The reporting manager every person gets, an active employee of this organization. Absent "
                + "for the caller, when the caller is an active employee here. Needed unless the organization has no "
                + "active employee yet.", nullable = true, example = "5")
        Long managerId,
        @Schema(description = "The people, as the preview returned them. At most 500.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "rows is required")
        @NotEmpty(message = "rows must list at least one person")
        @Size(max = 500, message = "at most 500 rows")
        List<@Valid @NotNull BulkInvitationRowDto> rows,
        @Schema(description = "Name of the uploaded file, kept in the import history. Any folder part is dropped and "
                + "control characters are removed. At most 255 characters.", nullable = true,
                example = "site-team.xlsx")
        @Size(max = 255, message = "fileName must be at most 255 characters")
        String fileName) {
}
