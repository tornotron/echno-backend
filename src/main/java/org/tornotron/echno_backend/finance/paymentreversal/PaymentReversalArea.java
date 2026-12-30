package org.tornotron.echno_backend.finance.paymentreversal;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;

/**
 * Payment reversals on the access matrix.
 *
 * <p>A reversal of a construction payment voucher or a contractor bill payment sits on that
 * payment's project, so the area is told apart by project: a role given a reversal permission on
 * one project, or limited to the projects its holder is on, acts on those projects' payments only.
 * A customer receipt sits on no project, so only a grant held across the organization reaches it.
 *
 * <p>Requesting is {@value #CREATE}, approving and executing a single-bill reversal is
 * {@value #APPROVE}, and the second approval a reversal touching several bills needs is
 * {@value #APPROVE_MULTI_BILL}. Which role holds the last is each organization's choice on its
 * Roles &amp; Permissions screen.
 */
@Component
public class PaymentReversalArea implements ScopeAwareArea {

    public static final String AREA = "payment-reversals";
    public static final String READ = "read";
    public static final String CREATE = "create";
    public static final String APPROVE = "approve";
    public static final String APPROVE_MULTI_BILL = "approve-multi-bill";

    @Override
    public String area() {
        return AREA;
    }

    @Override
    public boolean byProject() {
        return true;
    }
}
