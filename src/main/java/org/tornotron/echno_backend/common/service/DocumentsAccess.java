package org.tornotron.echno_backend.common.service;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Documents (files attached to projects and their records) on the access matrix. The area is told
 * apart by project: a grant limited to the projects a person is on, such as the client or owner's,
 * reads only the files shared with the client on those projects (#1144, part 2 of #1105).
 *
 * <p>The attachment list asks {@code @access.canOnAnyProject} and narrows to the projects the caller
 * reaches, and so do the files a project's details carry. Uploads, edits, deletes and the reports
 * keep a plain guard, which on this area counts only a grant held across the organization, so they
 * stay staff only.
 */
@Component
public class DocumentsAccess implements ScopeAwareArea {

    public static final String AREA = "documents";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
