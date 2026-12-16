package org.tornotron.echno_backend.modules.access.api;

import java.util.Set;

/**
 * The projects of one organization whose records a caller may act on one way, for an area whose
 * records are told apart only by project ({@link ScopeAwareArea#byProject}).
 *
 * <p>A list query adds it as a condition, so paging and totals stay right: no condition at all when
 * {@link #everything()} is true, otherwise the record's project must be one of {@link #projectIds()}.
 * A record outside any project passes only when {@code everything} is true. Nothing passes when the
 * caller holds nothing.
 *
 * @param everything whether every record of the organization passes
 * @param projectIds the projects whose records pass when {@code everything} is false
 */
public record ProjectReach(boolean everything, Set<Long> projectIds) {

    private static final ProjectReach ALL = new ProjectReach(true, Set.of());
    private static final ProjectReach NONE = new ProjectReach(false, Set.of());

    public ProjectReach {
        projectIds = everything || projectIds == null ? Set.of() : Set.copyOf(projectIds);
    }

    public static ProjectReach all() {
        return ALL;
    }

    public static ProjectReach none() {
        return NONE;
    }

    /**
     * The projects a filter admits a record on when the record names only its project. Links never
     * match such a record, so only the organization-wide and the whole-project parts count.
     */
    public static ProjectReach of(AccessFilter filter) {
        return filter.everything() ? ALL : new ProjectReach(false, filter.projectIds());
    }

    /** Whether a record on this project passes; null is a record outside any project. */
    public boolean admits(Long projectId) {
        return everything || (projectId != null && projectIds.contains(projectId));
    }

    /** True when no record can pass. */
    public boolean isEmpty() {
        return !everything && projectIds.isEmpty();
    }
}
