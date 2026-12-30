package org.tornotron.echno_backend.task.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.category.dto.CategoryDto;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.issue.dto.IssueDto;
import org.tornotron.echno_backend.task.enums.TaskStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Schema(description = "Full view of a task, with its resolved creator, assignees, category, issues "
        + "and attachments.")
@Builder(toBuilder = true)
public record TaskDto(
        @Schema(description = "Unique task id.", example = "108")
        Long id,

        @Schema(description = "Short task title.", example = "Pour foundation slab, block A")
        String title,

        @Schema(description = "Longer description of the work to be done.",
                example = "Complete formwork, reinforcement and concrete pour for the block A raft.")
        String description,

        @Schema(description = "Planned start of the task.", example = "2026-09-05T08:00:00")
        LocalDateTime startDate,

        @Schema(description = "Planned end of the task.", example = "2026-09-07T17:00:00")
        LocalDateTime endDate,

        @Schema(description = "Employee who created the task.")
        EmployeeDto creator,

        @Schema(description = "Id of the project the task belongs to.", example = "42")
        Long projectId,

        @Schema(description = "Employees assigned to the task.")
        Set<EmployeeDto> assignees,

        @Schema(description = "Category the task is filed under.")
        CategoryDto category,

        @Schema(nullable = true, description = "Sub-category within the work category, or null when none was given.",
                example = "Excavation")
        String subCategory,

        @Schema(description = "Completion of the task, as a percentage from 0 to 100.", example = "50.0")
        Double progress,

        @Schema(description = "Free-text tags applied to the task.", example = "[\"concrete\", \"structural\"]")
        List<String> tags,

        @Schema(description = "Creation timestamp.", example = "2026-09-01T10:15:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp of the last update.", example = "2026-09-06T14:30:00")
        LocalDateTime updatedAt,

        @Schema(description = "Current task status.", example = "IN_PROGRESS")
        TaskStatus status,

        @Schema(description = "Issues raised against the task.")
        List<IssueDto> issues,

        @Schema(description = "Files attached to the task.")
        List<AttachmentDto> attachments
) {
}
