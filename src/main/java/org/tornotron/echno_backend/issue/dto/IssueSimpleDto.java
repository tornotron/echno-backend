package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;

import java.time.LocalDateTime;

@Data
@Schema(description = "The short form of an issue.")
public class IssueSimpleDto {
    @Schema(description = "Issue id.")
    private Long id;
    @Schema(description = "Short title.")
    private String title;
    @Schema(description = "Free-text description.")
    private String description;
    @Schema(description = "Issue type.")
    private IssueType type;
    @Schema(description = "State of the issue.")
    private IssueStatus status;
    @Schema(description = "Urgency, or null if none was set.")
    private IssuePriority priority;
    @Schema(description = "UTC time the record was created.")
    private LocalDateTime createdAt;
    @Schema(description = "UTC time of the last change.")
    private LocalDateTime updatedAt;
    @Schema(description = "Employee id of the reporter.")
    private Long createdById;
    @Schema(description = "Reporter's name.")
    private String createdByName;
    @Schema(description = "Employee id of the assignee, or null.")
    private Long assignedToId;
    @Schema(description = "Assignee's name, or null.")
    private String assignedToName;
    @Schema(description = "Task it was found on, or null.")
    private Long taskId;
    @Schema(description = "Id of the project.")
    private Long projectId;
    @Schema(description = "Work category (domain) id, or null.")
    private Long categoryId;
}
