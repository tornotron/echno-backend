package org.tornotron.echno_backend.project.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import org.tornotron.echno_backend.project.enums.ProjectType;
import org.tornotron.echno_backend.task.dto.TaskDto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "Full view of a construction project, including its team, tasks, attachments "
        + "and overall progress.")
@Builder(toBuilder = true)
public record ProjectDto(
        @Schema(description = "Unique project id.", example = "42")
        Long id,

        @Schema(description = "Project name.", example = "Tower B, Riverside Residences")
        String projectName,

        @Schema(description = "Free-text description of the project. Null when not recorded.",
                example = "Twelve-storey residential tower, two basement levels, handover Q2 2027.",
                nullable = true)
        String description,

        @Schema(description = "Street address of the site, as one line.", example = "12 Marina Road, Mylapore")
        String projectAddress,

        @Schema(description = "Town or city the site is in. Null when not recorded.", example = "Chennai", nullable = true)
        String projectCity,

        @Schema(description = "Indian state or union territory the site is in, used to match statutory "
                + "compliances. Null when not recorded.", example = "Tamil Nadu", nullable = true)
        String projectState,

        @Schema(description = "Postal (PIN) code of the site. Null when not recorded.", example = "600004", nullable = true)
        String projectPostalCode,

        @Schema(description = "Creation timestamp.", example = "2026-08-01T09:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Id of the user who created the project. Null on projects created before "
                + "this was recorded.", example = "17", nullable = true)
        Long createdBy,

        @Schema(description = "When the project was last written. Null on projects not written since "
                + "this was recorded. It is a last-write stamp, so it is overwritten by the next edit "
                + "to any field: to read who moved the project's status and when, use "
                + "GET /api/v1/project/web/{id}/status-history.",
                example = "2026-08-28T16:41:12", nullable = true)
        LocalDateTime updatedAt,

        @Schema(description = "Id of the user who last wrote the project.", example = "17")
        Long updatedBy,

        @Schema(description = "Current project status.", example = "IN_PROGRESS")
        ProjectCreationStatus status,

        @Schema(description = "Construction category of the project.", example = "RESIDENTIAL")
        ProjectType projectType,

        @Schema(description = "Finance customer the project is billed to. Null when no client is set.",
                example = "6b1e9c22-9f8a-4a1b-9c0e-1d2f3a4b5c6d", nullable = true)
        UUID customerId,

        @Schema(description = "Employees assigned to the project team.")
        List<EmployeeDto> employees,

        @Schema(description = "Site latitude in decimal degrees.", example = "13.0827")
        Float projectLatitude,

        @Schema(description = "Site longitude in decimal degrees.", example = "80.2707")
        Float projectLongitude,

        @Schema(description = "Planned start date of the project.", example = "2026-09-01T00:00:00")
        LocalDateTime startDate,

        @Schema(description = "Planned completion date of the project.", example = "2027-06-30T00:00:00")
        LocalDateTime endDate,

        @Schema(description = "Overall completion of the project, as a percentage from 0 to 100. The "
                + "mean of the project's task progress values.", example = "35.0")
        Double progress,

        @Schema(description = "True when a system admin marked the project completed by hand while some "
                + "of its tasks were not complete. False for a project that completed because every task "
                + "did, and for any project that is not completed.", example = "false")
        Boolean completedManually,

        @Schema(description = "Tasks that belong to the project.")
        List<TaskDto> tasks,

        @Schema(description = "Files attached to the project.")
        List<AttachmentDto> attachments
) {
}
