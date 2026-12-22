package org.tornotron.echno_backend.people;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * The People dashboard on the access matrix. Its figures are counted over people and their
 * attendance, and attendance sits on a project, so the area is told apart by project: a grant
 * limited to the projects a person is on, the project manager's, reads on site and attendance for
 * those projects only. Headcount and leave name no project, so they need the organization-wide grant.
 */
@Component
public class PeopleDashboardAccess implements ScopeAwareArea {

    public static final String AREA = "people-dashboard";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
