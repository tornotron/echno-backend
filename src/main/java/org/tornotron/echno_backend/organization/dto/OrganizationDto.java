package org.tornotron.echno_backend.organization.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.project.dto.ProjectDto;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "An organization.")
@Builder(toBuilder = true)
public record OrganizationDto(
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

        @Schema(description = "Projects of the organisation.")
        List<ProjectDto> projects,

        @Schema(description = "Employees of the organisation.")
        List<EmployeeDto> employees,

        @Schema(description = "Whether the organisation is active.")
        Boolean isActive,

        @Schema(description = "Whether its evidence may be used in training datasets.")
        Boolean datasetConsent,

        @Schema(description = "Id of the user who created it.")
        Integer creatorId,

        @Schema(description = "Attached files.")
        List<AttachmentDto> attachments
) {
}
