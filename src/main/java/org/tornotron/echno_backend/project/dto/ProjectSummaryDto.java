package org.tornotron.echno_backend.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import org.tornotron.echno_backend.project.enums.ProjectType;

import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "A project as it appears in a list: every scalar field of the full project "
        + "view, without the team, the tasks or the attachments. Progress still means what it "
        + "means on the full view, the mean of the project's task progress, but it is read for "
        + "the whole page in one aggregate rather than by loading each project's tasks. The "
        + "member and task counts are read the same way.")
public record ProjectSummaryDto(
        @Schema(description = "Unique project id.", example = "42")
        Long id,

        @Schema(description = "Project name.", example = "Tower B, Riverside Residences")
        String projectName,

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
                + "this was recorded.", example = "2026-08-28T16:41:12", nullable = true)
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

        @Schema(description = "Site latitude in decimal degrees.", example = "13.0827")
        Float projectLatitude,

        @Schema(description = "Site longitude in decimal degrees.", example = "80.2707")
        Float projectLongitude,

        @Schema(description = "Planned start date of the project.", example = "2026-09-01T00:00:00")
        LocalDateTime startDate,

        @Schema(description = "Planned completion date of the project.", example = "2027-06-30T00:00:00")
        LocalDateTime endDate,

        @Schema(description = "Overall completion of the project, as a percentage from 0 to 100. The "
                + "same figure the full project view reports.", example = "35.0")
        Double progress,

        @Schema(description = "How many employees are on the project team. The size of the team the "
                + "full project view carries, read for the whole page in one aggregate.", example = "8")
        long memberCount,

        @Schema(description = "How many tasks the project has. The size of the task list the full "
                + "project view carries, read for the whole page in one aggregate.", example = "24")
        long taskCount
) {
}
