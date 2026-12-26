package org.tornotron.echno_backend.modules.workprogress.billing.service;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Contractor bills on the access matrix. A bill sits on the project of its contract, and so do the
 * contract's BOQ, deduction rules, milestone requirements, payments and payment authorizer, none of
 * which names an owner a grant could follow. So the area is told apart by project: a role given a
 * billing permission on one project, or limited to the projects its holder is on, acts on those
 * projects' bills only.
 *
 * <p>Every handler of the billing surface asks about the project it touches, through
 * {@code @access.canOn} where its path names the project and {@link BillingAccess} where it names a
 * contract, bill or something on them, and every list narrows to the projects the caller reaches.
 * The one plain guard left on the area, the document ingestion's BOQ writes, counts only a grant held
 * across the organization.
 */
@Component
public class BillingArea implements ScopeAwareArea {

    public static final String AREA = "progress-bills";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
