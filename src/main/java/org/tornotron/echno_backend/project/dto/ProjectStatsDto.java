package org.tornotron.echno_backend.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Headline figures for the projects a caller can see, counted in the database over the same search
 * and access filter as the project listing (#1130), so they hold however many projects there are.
 *
 * <p>Active and completed are the backend's groupings, so every client shows the same numbers:
 * active is open or approved, completed is completed or closed.
 */
@Schema(description = "Headline figures for the projects the caller can see.")
public record ProjectStatsDto(
        @Schema(description = "Every project the caller can see that matches the search.")
        long total,
        @Schema(description = "Count per status, keyed by the status name. Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Open or approved.")
        long active,
        @Schema(description = "Completed or closed.")
        long completed,
        @Schema(description = "Distinct cities across the projects, compared trimmed and ignoring case; projects with "
                + "no city are not counted.")
        long cities,
        @Schema(description = "Distinct employees on the teams of the projects, each counted once however many "
                + "teams they are on.")
        long workforce,
        @Schema(nullable = true, description = "Mean progress of the projects, each project's progress being the "
                + "mean of its tasks' progress as on the project itself, and 0 for a project with none. One decimal "
                + "place; null when no project matches.")
        Double averageProgress,
        @Schema(description = "Projects that have a team, that is at least one employee assigned.")
        long teams,
        @Schema(description = "Projects with an end date.")
        long withEndDate,
        @Schema(description = "Projects whose end date is still ahead.")
        long endingLater,
        @Schema(nullable = true, description = "Mean over the projects with tasks of the share of each project's "
                + "tasks that are completed, as a percentage to one decimal place; null when no project has tasks.")
        Double taskCompletion) {
}
