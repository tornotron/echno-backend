package org.tornotron.echno_backend.modules.access.api;

/**
 * Declares that an area applies {@link AccessService#filter} in its list and get queries, so a
 * grant on it can carry a scope other than {@link AccessScope#ALL}. An area registers by
 * declaring a bean of this type.
 *
 * <p>A grant with a narrower scope on an area that does not register would read as all records,
 * since nothing narrows its queries, so the Roles &amp; Permissions screen refuses one.
 */
public interface ScopeAwareArea {

    /** The area's id, the part before the colon in its permissions. */
    String area();

    /**
     * Whether the area tells its records apart only by the project they sit on, as the schedule,
     * progress and quality records do. Such an area offers only {@link AccessScope#ALL} and
     * {@link AccessScope#ASSIGNED_PROJECTS}, since its records name no owner or related person.
     *
     * <p>It also changes what a plain {@code @access.can} guard on the area means: there it counts
     * only a grant held across the organization with scope {@code ALL}. A project-limited grant counts
     * only where a handler asks about its project, through {@code @access.canOn} or
     * {@link CallerAccess#canOn}, or narrows its list to {@link CallerAccess#projectsReached}. So a
     * handler nobody converted stays organization-wide, as it was before the area registered, and a
     * client limited to one project is refused there instead of reading every project.
     */
    default boolean byProject() {
        return false;
    }

    /** An area told apart by project, for a module that registers one without a class of its own. */
    static ScopeAwareArea byProject(String area) {
        return new ScopeAwareArea() {
            @Override
            public String area() {
                return area;
            }

            @Override
            public boolean byProject() {
                return true;
            }
        };
    }
}
