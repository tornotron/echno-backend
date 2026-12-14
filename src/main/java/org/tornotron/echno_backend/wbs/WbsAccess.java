package org.tornotron.echno_backend.wbs;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * The WBS and the schedule on the access matrix. Every element sits on one project and names no
 * owner, so the area is told apart by project: a grant limited to the projects a person is on, such
 * as the client or owner's, reads the schedule of those projects only.
 *
 * <p>Every read handler names its project in the path and asks {@code @access.canOn} about it, and
 * the service refuses an element of another project addressed through that path. The write handlers
 * keep a plain guard, which on this area counts only a grant held across the organization.
 */
@Component
public class WbsAccess implements ScopeAwareArea {

    public static final String AREA = "wbs";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
