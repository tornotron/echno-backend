package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.project.dto.ProjectDto;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "An organization.")
public class OrganizationDto {
    @Schema(description = "Organisation id.")
    private Long id;
    @Schema(description = "Organisation name.")
    private String organizationName;
    @Schema(description = "Postal address.")
    private String organizationAddress;
    @Schema(description = "Contact email.")
    private String organizationEmail;
    @Schema(description = "Contact phone.")
    private String organizationPhone;
    @Schema(description = "Website address.")
    private String organizationWebsite;
    @Schema(description = "Logo image reference.")
    private String organizationLogo ;
    @Schema(description = "UTC time the record was created.")
    private LocalDateTime createdAt;
    @Schema(description = "Projects of the organisation.")
    private List<ProjectDto> projects;
    @Schema(description = "Employees of the organisation.")
    private List<EmployeeDto> employees;
    @Schema(description = "Whether the organisation is active.")
    private Boolean isActive;
    @Schema(description = "Whether its evidence may be used in training datasets.")
    private Boolean datasetConsent;
    @Schema(description = "Id of the user who created it.")
    private Integer creatorId;
    @Schema(description = "Attached files.")
    private List<AttachmentDto> attachments;
}
