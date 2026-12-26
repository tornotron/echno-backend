package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;

/**
 * The fields a partial issue update may carry, and the type each one is read as.
 *
 * <p>See {@code org.tornotron.echno_backend.task.dto.TaskUpdateFieldsDto} for why the endpoint
 * keeps the map at runtime and publishes this as its schema. Nothing deserializes into this class.
 *
 * <p>Its field list is kept honest by {@code PartialUpdateSchemaContractTest}, which reads the keys
 * {@code IssueService.partialUpdateAnIssue} actually accepts out of that method's source.
 */
@Schema(description = "Fields a partial issue update may change. "
        + "Every field is optional and an absent field is left untouched. A field this schema "
        + "declares nullable is cleared by sending an explicit null; a field it does not declare "
        + "nullable refuses a null with a 400 rather than clearing. Keys not listed here are "
        + "ignored.")
public record IssueUpdateFieldsDto(
        @Schema(nullable = true, description = "Short issue title.", example = "Rebar spacing off on grid C")
        String title,

        @Schema(nullable = true, description = "Longer description of the issue.",
                example = "Spacing measured at 220 mm against a specified 200 mm across grid C.")
        String description,

        @Schema(description = "Category of the issue. Cannot be cleared: a null or blank value is "
                + "refused with a 400 rather than applied.")
        IssueType type,

        @Schema(description = "Lifecycle status of the issue. Cannot be cleared: a null or blank value "
                + "is refused with a 400 rather than applied.")
        IssueStatus status,

        @Schema(nullable = true, description = "How urgently the issue wants attention. Send null to "
                + "clear it, the way an issue is unassigned: no column constraint requires a value, "
                + "and an issue can stop being ranked without stopping being an issue.",
                example = "high")
        IssuePriority priority,

        @Schema(nullable = true, description = "Id of the employee the issue is assigned to. The employee must belong to "
                + "the caller's organization. Send null to unassign the issue.", example = "17")
        Long assignedToId,

        @Schema(nullable = true, description = "Id of the task the issue was found on. Send null to "
                + "unlink the task; the issue then keeps its project. A new task brings its own project "
                + "unless projectId is sent with it. The issue must still end up with a project or a "
                + "domain.", example = "42")
        Long taskId,

        @Schema(nullable = true, description = "Id of the project the issue belongs to. Must be the "
                + "task's project when the issue has a task. Send null to clear it, which is refused "
                + "when it would leave the issue with neither a project nor a domain.", example = "7")
        Long projectId,

        @Schema(nullable = true, description = "Id of the work category that is the issue's domain. "
                + "Send null to clear it, which is refused when it would leave the issue with neither "
                + "a project nor a domain.", example = "3")
        Long categoryId
) {
}
