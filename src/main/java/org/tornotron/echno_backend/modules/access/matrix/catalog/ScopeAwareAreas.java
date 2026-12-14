package org.tornotron.echno_backend.modules.access.matrix.catalog;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * The areas that filter their records by scope, collected from the {@link ScopeAwareArea} beans
 * at boot. Every other area takes only grants with scope {@code ALL}.
 */
@Component
public class ScopeAwareAreas {

    private static final Set<AccessScope> BY_PROJECT_SCOPES = Set.of(AccessScope.ALL, AccessScope.ASSIGNED_PROJECTS);

    private final Set<String> areas;
    private final Set<String> byProject;

    public ScopeAwareAreas(List<ScopeAwareArea> registered) {
        this.areas = registered.stream().map(ScopeAwareArea::area).collect(Collectors.toUnmodifiableSet());
        this.byProject = registered.stream().filter(ScopeAwareArea::byProject).map(ScopeAwareArea::area)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Whether the area narrows its queries by scope, so a grant on it may carry any scope. */
    public boolean isScopeAware(String area) {
        return areas.contains(area);
    }

    /** Whether the area tells its records apart only by project ({@link ScopeAwareArea#byProject}). */
    public boolean isByProject(String area) {
        return byProject.contains(area);
    }

    /** Whether a grant on the area may carry this scope. */
    public boolean admitsScope(String area, AccessScope scope) {
        if (scope == AccessScope.ALL) {
            return true;
        }
        if (!isScopeAware(area)) {
            return false;
        }
        return !isByProject(area) || BY_PROJECT_SCOPES.contains(scope);
    }

    public Set<String> all() {
        return areas;
    }
}
