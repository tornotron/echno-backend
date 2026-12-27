package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.IssueComment.dto.IssueCommentDto;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "An issue raised on a project.")
public record IssueDto(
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

        @Schema(description = "Comments on the issue.")
        List<IssueCommentDto> issueComments,

        @Schema(description = "Attached files.")
        List<AttachmentDto> attachments,

        @Schema(description = "Task it was found on, or null.")
        Long taskId,

        @Schema(description = "Title of that task, or null.")
        String taskName,

        @Schema(description = "Id of the project.")
        Long projectId,

        @Schema(description = "Name of the project.")
        String projectName,

        @Schema(description = "Work category (domain) id, or null.")
        Long categoryId,

        @Schema(description = "Work category name, or null.")
        String categoryName
) {
}
