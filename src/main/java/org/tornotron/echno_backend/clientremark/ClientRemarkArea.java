package org.tornotron.echno_backend.clientremark;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Client remarks on the access matrix.
 *
 * <p>A remark sits on its item's project, so the area is told apart by project: the Client / Owner
 * holds {@value #CREATE} on the projects it is a member of, and staff hold {@value #READ} and
 * {@value #RESOLVE} the same way. Resolving also needs the caller to be the person the remark went to
 * or someone who may edit the item; the permission is what lets an organization take resolving away
 * from a role.
 */
@Component
public class ClientRemarkArea implements ScopeAwareArea {

    public static final String AREA = "client-remarks";
    public static final String READ = "read";
    public static final String CREATE = "create";
    public static final String RESOLVE = "resolve";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
