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
    private Long id;
    private String organizationName;
    private String organizationAddress;
    private String organizationEmail;
    private String organizationPhone;
    private String organizationWebsite;
    private String organizationLogo ;
    private LocalDateTime createdAt;
    private List<ProjectDto> projects;
    private List<EmployeeDto> employees;
    private Boolean isActive;
    private Boolean datasetConsent;
    private Integer creatorId;
    private List<AttachmentDto> attachments;
}
