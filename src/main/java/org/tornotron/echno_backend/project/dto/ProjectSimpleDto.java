package org.tornotron.echno_backend.project.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import org.tornotron.echno_backend.project.enums.ProjectType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "Condensed view of a construction project without its team, tasks or attachments. "
        + "Returned when a project is created.")
@Builder(toBuilder = true)
public record ProjectSimpleDto(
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
                + "mean of the project's task progress values, the same figure the full project view "
                + "reports. Zero for a project that has no tasks yet.", example = "35.0")
        Double progress
) {
}
