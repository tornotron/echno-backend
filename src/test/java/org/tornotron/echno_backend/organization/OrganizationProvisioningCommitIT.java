package org.tornotron.echno_backend.organization;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.service.AttendanceDefaultsSeeder;
import org.tornotron.echno_backend.category.WorkCategorySeeder;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.finance.budget.service.CostCategorySeeder;
import org.tornotron.echno_backend.finance.ledger.repositories.AccountRepository;
import org.tornotron.echno_backend.finance.ledger.service.ChartOfAccountsSeeder;
import org.tornotron.echno_backend.finance.settings.FinanceSettingsRepository;
import org.tornotron.echno_backend.finance.settings.FinanceSettingsService;
import org.tornotron.echno_backend.leave.LeavePolicyDefaultsSeeder;
import org.tornotron.echno_backend.leave.LeavePolicyRepository;
import org.tornotron.echno_backend.modules.access.api.AccessStartingRoles;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The path a real organization takes: created in a transaction that commits, with its defaults
 * seeded from the after-commit callback. The seeders used to join the committed transaction there,
 * so everything they wrote was silently lost and a new organization had no leave policies and no
 * chart of accounts (tornotron/echno-deployment#174).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({OrganizationProvisioning.class, OrganizationOnboardingSeeder.class, ChartOfAccountsSeeder.class,
        CostCategorySeeder.class, FinanceSettingsService.class, LeavePolicyDefaultsSeeder.class,
        WorkCategorySeeder.class, AttendanceDefaultsSeeder.class, TenantEntityHelper.class, JpaAuditingConfig.class})
class OrganizationProvisioningCommitIT extends AbstractIntegrationTest {

    @Autowired
    private OrganizationProvisioning provisioning;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LeavePolicyRepository leavePolicyRepo;

    @Autowired
    private AccountRepository accountRepo;

    @Autowired
    private FinanceSettingsRepository financeSettingsRepo;

    /** Starting roles are another table's business; this test is about what commits. */
    @MockitoBean
    private AccessStartingRoles startingRoles;

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void defaultsSeededAfterTheCreatingTransactionCommits_areKept() {
        TenantContext.clear();
        OrganizationCreationDto details = OrganizationCreationDto.builder()
                .organizationName("Committed Onboarding Org " + System.nanoTime())
                .organizationEmail("committed." + System.nanoTime() + "@example.test")
                .organizationAddress("")
                .organizationPhone("")
                .build();

        Long created = new TransactionTemplate(transactionManager)
                .execute(status -> provisioning.provision(details, null).getId());

        TenantContext.setCurrentOrgId(created);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(leavePolicyRepo.findByOrganizationId(created)).as("default leave policies").hasSize(5);
            assertThat(accountRepo.existsByOrganizationId(created)).as("chart of accounts").isTrue();
            assertThat(financeSettingsRepo.findByOrganization_Id(created)).as("finance settings").isPresent();
        });
    }
}
