package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "An organization without its contents: the scalar columns, and on the "
        + "summary list the employee and project counts and the resolved logo URL. A create or an "
        + "update replies with the same shape but leaves those three null, because it does not "
        + "read them.")
public record OrganizationSimpleDto(
        @Schema(description = "Organisation id.")
        Long id,

        @Schema(description = "Organisation name.")
        String organizationName,

        @Schema(description = "Postal address.")
        String organizationAddress,

        @Schema(description = "Contact email.")
        String organizationEmail,

        @Schema(description = "Contact phone.")
        String organizationPhone,

        @Schema(description = "Website address.")
        String organizationWebsite,

        @Schema(description = "Logo image reference.")
        String organizationLogo,

        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,

        @Schema(description = "Whether the organisation is active.")
        Boolean isActive,

        @Schema(description = "Id of the user who created it.")
        Integer creatorId,

        @Schema(description = "How many employees the organization has. Read for the whole list in "
                + "one aggregate on the summary endpoint; null on a create or update reply.",
                example = "42", nullable = true)
        Long employeeCount,

        @Schema(description = "How many projects the organization has. Read for the whole list in "
                + "one aggregate on the summary endpoint; null on a create or update reply.",
                example = "7", nullable = true)
        Long projectCount,

        @Schema(description = "Download URL of the organization's current logo, resolved from its "
                + "latest ORGANIZATION_LOGO attachment the way the full view's attachment list is. "
                + "Null where there is no logo, and on a create or update reply.",
                example = "https://cdn.example/echno/organizations/12/logo.png?X-Amz-Signature=...",
                nullable = true)
        String logoUrl
) {
}
