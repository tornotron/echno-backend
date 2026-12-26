package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.tornotron.echno_backend.IssueComment.dto.IssueCommentDto;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "An issue raised on a project.")
public class IssueDto {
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
    @Schema(description = "Comments on the issue.")
    private List<IssueCommentDto> issueComments;
    @Schema(description = "Attached files.")
    private List<AttachmentDto> attachments;
    @Schema(description = "Task it was found on, or null.")
    private Long taskId;
    @Schema(description = "Title of that task, or null.")
    private String taskName;
    @Schema(description = "Id of the project.")
    private Long projectId;
    @Schema(description = "Name of the project.")
    private String projectName;
    @Schema(description = "Work category (domain) id, or null.")
    private Long categoryId;
    @Schema(description = "Work category name, or null.")
    private String categoryName;
}
