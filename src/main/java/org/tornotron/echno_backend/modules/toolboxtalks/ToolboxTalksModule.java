package org.tornotron.echno_backend.modules.toolboxtalks;

import java.util.List;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.module.EchnoModule;
import org.tornotron.echno_backend.common.module.ModuleManifest;
import org.tornotron.echno_backend.common.module.NavDescriptor;

/**
 * The manifest of the Toolbox Talks module.
 *
 * <p>Paywalled on {@value #FEATURE_KEY}, which the module's feature seed grants on every plan,
 * so no tenant goes dark on cutover. The kill switch is {@code echno.modules.toolbox-talks.enabled},
 * read by the registry for the request surface and by {@link ToolboxTalksModuleEnabled} for
 * anything scheduled.
 *
 * <p>The permissions are the {@code toolbox-talks} actions its endpoints check through
 * {@code @access.can}: {@code read} for the list, a talk, its photos and its PDF, {@code create} to
 * schedule one, and {@code edit} for everything done to a scheduled talk (details, attendees,
 * photos, recording it). Any member reads a talk; the system admin, the project manager and the
 * safety officer run one. The manifest used to declare {@code toolbox-talks:manage}, which no guard
 * checked, so granting it did nothing.
 */
@Component
public class ToolboxTalksModule implements EchnoModule {

    public static final String ID = "toolbox-talks";
    public static final String FEATURE_KEY = "MODULE_TOOLBOX_TALKS";

    public static final String PERMISSION_READ = ID + ":read";
    public static final String PERMISSION_CREATE = ID + ":create";
    public static final String PERMISSION_EDIT = ID + ":edit";

    static final String ROUTE_ROOT = "/users/dashboard/" + ID;
    // The web sidebar has no safety section of its own; talks sit with the inspections, the
    // other site-safety records, so the safety officer finds them in one place.
    static final String NAV_SECTION = "inspections";

    static final List<String> PERMISSIONS = List.of(PERMISSION_READ, PERMISSION_CREATE, PERMISSION_EDIT);

    static final List<NavDescriptor> NAV = List.of(
            new NavDescriptor("Toolbox Talks", NAV_SECTION, ROUTE_ROOT, "hard-hat", List.of(PERMISSION_READ)));

    private static final ModuleManifest MANIFEST = new ModuleManifest(
            ID,
            "Toolbox Talks",
            "0.1.0",
            FEATURE_KEY,
            List.of(),
            PERMISSIONS,
            NAV,
            false);

    @Override
    public ModuleManifest manifest() {
        return MANIFEST;
    }
}
