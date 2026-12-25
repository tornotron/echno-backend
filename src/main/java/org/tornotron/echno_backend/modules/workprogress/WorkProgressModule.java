package org.tornotron.echno_backend.modules.workprogress;

import java.util.List;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.module.EchnoModule;
import org.tornotron.echno_backend.common.module.ModuleManifest;

/**
 * The manifest of the Work Progress module: progress inspections of schedule activities, and the
 * sub-contract billing chain that rests on them, running account and milestone bills from the
 * claim through measurement and certification to final approval
 * ({@code docs/specs/2026-09-28-work-progress-inspection.md},
 * {@code docs/specs/2026-10-04-ra-milestone-billing.md},
 * {@code docs/specs/2026-11-08-billing-in-inspection-and-payments.md}).
 *
 * <p>Paywalled on {@value #FEATURE_KEY}, which the module's feature seed grants on every plan, so
 * no tenant goes dark on release. The schedule it inspects is the core WBS; this module holds only
 * what is recorded against it. It publishes no nav entry: its screens sit on the project page's
 * WBS tab.
 *
 * <p>The permissions are the ones its endpoints check: {@code progress} for the progress record
 * and {@code progress-bills} for the billing chain and its payments, both areas of the access
 * catalog. {@code progress-bills:authorize-payment} is checked in code by the payment authorizers.
 * The manifest used to declare a {@code work-progress:*} vocabulary of its own that no guard
 * checked, so granting any of it did nothing. Because none of these keys is in the module's own
 * area, the Roles screen lists the module under those two areas and gives it no area of its own.
 */
@Component
public class WorkProgressModule implements EchnoModule {

    public static final String ID = "work-progress";
    public static final String FEATURE_KEY = "MODULE_WORK_PROGRESS";

    public static final String PERMISSION_PROGRESS_READ = "progress:read";
    public static final String PERMISSION_PROGRESS_CREATE = "progress:create";
    public static final String PERMISSION_BILLS_READ = "progress-bills:read";
    public static final String PERMISSION_BILLS_PREPARE = "progress-bills:prepare";
    public static final String PERMISSION_BILLS_EDIT = "progress-bills:edit";
    public static final String PERMISSION_BILLS_VERIFY = "progress-bills:verify";
    public static final String PERMISSION_BILLS_CERTIFY = "progress-bills:certify";
    public static final String PERMISSION_BILLS_APPROVE = "progress-bills:approve";
    public static final String PERMISSION_BILLS_AUTHORIZE_PAYMENT = "progress-bills:authorize-payment";

    static final List<String> PERMISSIONS = List.of(PERMISSION_PROGRESS_READ, PERMISSION_PROGRESS_CREATE,
            PERMISSION_BILLS_READ, PERMISSION_BILLS_PREPARE, PERMISSION_BILLS_EDIT, PERMISSION_BILLS_VERIFY,
            PERMISSION_BILLS_CERTIFY, PERMISSION_BILLS_APPROVE, PERMISSION_BILLS_AUTHORIZE_PAYMENT);

    private static final ModuleManifest MANIFEST = new ModuleManifest(
            ID,
            "Work Progress",
            "0.2.0",
            FEATURE_KEY,
            List.of(),
            PERMISSIONS,
            List.of(),
            false);

    @Override
    public ModuleManifest manifest() {
        return MANIFEST;
    }
}
