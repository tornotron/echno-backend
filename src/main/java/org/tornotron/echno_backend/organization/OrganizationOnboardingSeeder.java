package org.tornotron.echno_backend.organization;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.category.WorkCategorySeeder;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.finance.budget.service.CostCategorySeeder;
import org.tornotron.echno_backend.finance.ledger.service.ChartOfAccountsSeeder;
import org.tornotron.echno_backend.finance.settings.FinanceSettingsService;
import org.tornotron.echno_backend.leave.LeavePolicyDefaultsSeeder;

/**
 * Seeds the per-organization defaults a freshly created organization needs to be usable: the
 * chart of accounts, the budget cost categories, the finance-settings row, and the default leave
 * types (Casual, Sick, Earned, Maternity, Paternity).
 *
 * <p>Every step is idempotent (each underlying seeder skips an org that already has the data) and
 * independently guarded: a failure in one seed is logged and the remaining seeds still run, so a
 * seed problem leaves the organization usable and back-fillable rather than half-provisioned. None
 * of these seeds is critical to the organization existing; the critical work (creating the org, its
 * Keycloak group, and making the creator its system-admin) is done in the creating transaction, and
 * this seeding is deliberately run after that transaction commits so a seed failure can never roll
 * the new organization back.
 *
 * <p>Posting-account mappings are intentionally not seeded here: a posting role has no per-org row
 * until an org overrides it, and until then it resolves to the configured default account by code
 * against the chart seeded above. Seeding the chart is therefore all that posting needs to work; a
 * mapping row would only pin a role to an account the org had not chosen to fix.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrganizationOnboardingSeeder {

    private final ChartOfAccountsSeeder chartOfAccountsSeeder;
    private final CostCategorySeeder costCategorySeeder;
    private final FinanceSettingsService financeSettingsService;
    private final LeavePolicyDefaultsSeeder leavePolicyDefaultsSeeder;
    private final WorkCategorySeeder workCategorySeeder;
    private final PlatformTransactionManager transactionManager;

    /**
     * Seeds the finance defaults for the given organization. Sets the tenant context to that
     * organization for the duration of the seed and restores the previous context afterwards, so it
     * can be called safely outside a request that is already tenant-scoped.
     *
     * <p>The chart of accounts is seeded first because the cost categories map to its expense
     * accounts by code; the finance-settings row is materialized last.
     *
     * @param organizationId the id of the newly created organization to seed.
     */
    public void seedFinanceDefaults(Long organizationId) {
        seed(organizationId, false);
    }

    /**
     * The same seeding, for a caller whose transaction has just committed (a
     * {@code TransactionSynchronization#afterCommit} callback). The committed transaction's
     * resources are still bound to the thread there, so a seeder that only joins the current
     * transaction would write into one that never commits again and lose everything it seeded.
     * Each step therefore runs in a new transaction of its own.
     *
     * @param organizationId the id of the newly created, already committed organization.
     */
    public void seedFinanceDefaultsAfterCommit(Long organizationId) {
        seed(organizationId, true);
    }

    private void seed(Long organizationId, boolean ownTransactions) {
        Long previous = TenantContext.getCurrentOrgId();
        TenantContext.setCurrentOrgId(organizationId);
        try {
            runQuietly("chart of accounts", organizationId, ownTransactions, () -> chartOfAccountsSeeder.seedDefaults());
            runQuietly("cost categories", organizationId, ownTransactions, () -> costCategorySeeder.seedDefaults());
            runQuietly("finance settings", organizationId, ownTransactions, () -> financeSettingsService.getOrCreate());
            runQuietly("leave policies", organizationId, ownTransactions, () -> leavePolicyDefaultsSeeder.seedDefaults());
            runQuietly("work categories", organizationId, ownTransactions, () -> workCategorySeeder.seedDefaults());
        } finally {
            if (previous == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrentOrgId(previous);
            }
        }
    }

    /**
     * Runs one seed step, logging and swallowing any failure so the remaining steps still run. Each
     * seeder is transactional in its own right, so a failed step rolls back only its own work.
     */
    private void runQuietly(String what, Long organizationId, boolean ownTransaction, Runnable seed) {
        try {
            if (ownTransaction) {
                TransactionTemplate transaction = new TransactionTemplate(transactionManager);
                transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                transaction.executeWithoutResult(status -> seed.run());
            } else {
                seed.run();
            }
        } catch (Exception e) {
            log.error("Failed to seed {} for organization {}: {}", what, organizationId, e.getMessage(), e);
        }
    }
}
