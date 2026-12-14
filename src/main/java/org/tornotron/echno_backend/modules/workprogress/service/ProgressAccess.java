package org.tornotron.echno_backend.modules.workprogress.service;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Progress inspections on the access matrix. Each one sits on the project of the activity it
 * inspected and names no owner a grant could follow, so the area is told apart by project: a grant
 * limited to the projects a person is on, such as the client or owner's, reads those projects'
 * progress only.
 *
 * <p>The read handlers narrow the list to the projects the caller reaches and report an inspection
 * on any other project as missing. Recording progress keeps a plain guard, which on this area
 * counts only a grant held across the organization.
 */
@Component
public class ProgressAccess implements ScopeAwareArea {

    public static final String AREA = "progress";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
