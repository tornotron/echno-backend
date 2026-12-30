package org.tornotron.echno_backend.issue.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.issue.enums.IssuePriority;
import org.tornotron.echno_backend.issue.enums.IssueStatus;

@Schema(description = "Details of a new issue.")
@Builder(toBuilder = true)
public record IssueCreationDto(
        /** The column is VARCHAR(255); the cap matches it rather than the shorter figure that never ran. */
        @Schema(description = "Short title.")
        @NotBlank
        @Size(min = 3, max = 255, message = "Title must be between 3 and 255 characters")
        String title,

        @Schema(description = "The task the issue was found on. Optional. When given, the issue takes "
                + "the task's project, and the task's work category as its domain unless categoryId "
                + "names another.", example = "42")
        Long taskId,

        @Schema(description = "The project the issue belongs to. An issue needs a project or a domain "
                + "(categoryId), and a task supplies its own project, so this is required only when "
                + "neither a task nor a domain is given. Must be the task's project when both are sent.",
                example = "7")
        Long projectId,

        @Schema(description = "The issue's domain: the id of the work category it concerns (for "
                + "example Concrete Works or Masonry Works), from the same list tasks are classified "
                + "under. An issue needs a project or a domain.", example = "3")
        Long categoryId,

        /**
         * The column is TEXT. The cap sits well above what the form offers rather than at the 500
         * that was written here and never ran, and the message no longer claims a minimum of ten
         * that the constraint never asked for.
         */
        @Schema(description = "Free-text description.")
        @NotBlank
        @Size(min = 5, max = 2000, message = "Description must be between 5 and 2000 characters")
        String description,

        /**
         * The name the column, the entity and now every client use.
         *
         * <p>It carried a {@code @JsonAlias("issueType")} for one release, because echno-core sent the
         * field under that name and reaches the deployed web app only through a package release, so
         * the name could not change on both sides at once. echno-core 2.2.0 sends {@code type} and the
         * deployed web app is on it, so the alias is gone and this is the only name accepted.
         */
        @Schema(description = "Issue type: technical, design, quality, safety, material, equipment, labour, weather, permit or coordination.")
        @NotNull
        @Enumerated(EnumType.STRING)
        String type,

        /**
         * The state the issue starts in. Optional, and {@code open} is the only value accepted:
         * raising an issue is open to every member of the tenant, while moving one is not, so any
         * other starting value would be a state the same caller could not have reached by asking
         * for it. See {@code IssueService.addIssue}.
         */
        @Schema(description = "State the issue starts in. Optional, and open is the only value "
                + "accepted, so leaving it out is the same as sending open. Every later state change "
                + "goes through PATCH /issues/{id}, which only a system-admin or project-manager may "
                + "call; being able to raise an issue that is already resolved or closed would hand "
                + "every member the one move that endpoint exists to withhold.",
                example = "open", allowableValues = {"open"})
        IssueStatus status,

        /**
         * How urgently the issue wants attention. Optional: an issue raised without one has none, and
         * no starting value is invented for it. The web form defaults its select to {@code medium} and
         * sends that, so in practice most issues arrive with a priority; one raised by a client that
         * offers no such control simply has none.
         */
        @Schema(description = "How urgently the issue wants attention. Optional: an issue raised "
                + "without one has none, and none is inferred. Change it later through "
                + "PATCH /issues/{id}.",
                example = "medium")
        IssuePriority priority,

        /**
         * The assignee. Optional, and the only person on this payload the caller names: an issue may
         * be raised for somebody else to fix.
         *
         * <p>There is deliberately no field for who raised it. That is the signed-in caller, stamped
         * in {@code IssueService.addIssue}. It used to be a {@code createdById} the caller sent,
         * checked only for being an employee of the tenant, so any member could raise an issue
         * recorded as somebody else's. Clients that still send it keep working, because a property no
         * payload declares is ignored rather than refused.
         */
        @Schema(description = "Employee id of the assignee, or null.")
        Long assignedToId
) {
}
