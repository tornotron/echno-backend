package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;

import java.time.LocalDateTime;

@Schema(description = "The short form of an issue.")
public record IssueSimpleDto(
        @Schema(description = "Issue id.")
        Long id,

        @Schema(description = "Short title.")
        String title,

        @Schema(description = "Free-text description.")
        String description,

        @Schema(description = "Issue type.")
        IssueType type,

        @Schema(description = "State of the issue.")
        IssueStatus status,

        @Schema(description = "Urgency, or null if none was set.")
        IssuePriority priority,

        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,

        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt,

        @Schema(description = "Employee id of the reporter.")
        Long createdById,

        @Schema(description = "Reporter's name.")
        String createdByName,

        @Schema(description = "Employee id of the assignee, or null.")
        Long assignedToId,

        @Schema(description = "Assignee's name, or null.")
        String assignedToName,

        @Schema(description = "Task it was found on, or null.")
        Long taskId,

        @Schema(description = "Id of the project.")
        Long projectId,

        @Schema(description = "Work category (domain) id, or null.")
        Long categoryId
) {
}
