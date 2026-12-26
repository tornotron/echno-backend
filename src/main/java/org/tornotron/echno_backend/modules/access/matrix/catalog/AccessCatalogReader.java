package org.tornotron.echno_backend.modules.access.matrix.catalog;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.module.ModuleManifest;
import org.tornotron.echno_backend.common.module.ModuleRegistry;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.guard.EnforcedPermissions;

/**
 * The catalog as the screen needs it: the areas in {@link AccessCatalog}, the permissions module
 * manifests declare, and for each action whether a guard enforces it. An action nothing enforces
 * is shown as not yet controlled here, with no choice to make, until its area is converted. An
 * area that filters its records by scope says so, and only such an area offers a scope other than
 * all records. A module whose permissions all sit in catalog areas gets no area of its own.
 */
@Component
public class AccessCatalogReader {

    /** Where a module with no entry in {@link AccessCatalog} is listed. */
    static final String MODULES_SECTION = "Modules";

    /** One action of an area, and whether some guard checks it. */
    @Schema(description = "One action of a permission area, and whether any guard checks it.")
    public record ActionEntry(@Schema(description = "Action name.") String action, @Schema(description = "Whether any endpoint checks it.") boolean enforced) {
    }

    /**
     * One area with its actions.
     *
     * @param scopeAware whether the area filters its records by scope, so a grant on it may cover
     *                   fewer than all records
     */
    @Schema(description = "One permission area with its actions.")
    public record AreaEntry(@Schema(description = "Area id.") String id, @Schema(description = "Display name.") String label, @Schema(description = "Heading it is grouped under.") String section, @Schema(description = "Actions of the area.") List<ActionEntry> actions, @Schema(description = "Whether grants can be narrowed by scope.") boolean scopeAware) {
    }

    private final ModuleRegistry modules;
    private final EnforcedPermissions enforced;
    private final ScopeAwareAreas scopeAware;

    public AccessCatalogReader(ModuleRegistry modules, EnforcedPermissions enforced, ScopeAwareAreas scopeAware) {
        this.modules = modules;
        this.enforced = enforced;
        this.scopeAware = scopeAware;
    }

    /** Every area, in the catalog's order, then the modules it does not list, by id. */
    public List<AreaEntry> areas() {
        Map<String, Draft> drafts = new LinkedHashMap<>();
        AccessCatalog.areas().forEach(area ->
                drafts.put(area.id(), new Draft(area.label(), area.section(), new LinkedHashSet<>(area.actions()))));
        for (ModuleManifest manifest : modules.installed()) {
            List<String> ownActions = modules.permissions(manifest.id()).stream()
                    .map(AccessPermission::of)
                    .filter(permission -> permission.area().equals(manifest.id()))
                    .map(AccessPermission::action)
                    .toList();
            if (ownActions.isEmpty() && !drafts.containsKey(manifest.id())) {
                // Every key the module declares sits in an area of the catalog, so the module has
                // nothing of its own to offer and an area here would hold only unchecked actions.
                continue;
            }
            Draft draft = drafts.computeIfAbsent(manifest.id(), id -> new Draft(
                    manifest.name(), MODULES_SECTION, new LinkedHashSet<>(AccessCatalog.COMMON_ACTIONS)));
            draft.actions().addAll(ownActions);
        }
        List<AreaEntry> areas = new ArrayList<>();
        drafts.forEach((id, draft) -> areas.add(new AreaEntry(id, draft.label(), draft.section(),
                draft.actions().stream()
                        .map(action -> new ActionEntry(action, enforced.isEnforced(new AccessPermission(id, action))))
                        .toList(),
                scopeAware.isScopeAware(id))));
        return areas;
    }

    /** Whether the catalog or a module manifest declares this permission. */
    public boolean declares(AccessPermission permission) {
        return areas().stream().anyMatch(area -> area.id().equals(permission.area())
                && area.actions().stream().anyMatch(entry -> entry.action().equals(permission.action())));
    }

    private record Draft(String label, String section, Set<String> actions) {
    }
}
