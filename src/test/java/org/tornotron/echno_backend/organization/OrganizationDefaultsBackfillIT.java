package org.tornotron.echno_backend.organization;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.service.AttendanceDefaultsSeeder;
import org.tornotron.echno_backend.category.WorkCategorySeeder;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.startup.StartupTaskState;
import org.tornotron.echno_backend.finance.budget.service.CostCategorySeeder;
import org.tornotron.echno_backend.finance.ledger.service.ChartOfAccountsSeeder;
import org.tornotron.echno_backend.finance.settings.FinanceSettingsService;
import org.tornotron.echno_backend.leave.LeavePolicy;
import org.tornotron.echno_backend.leave.LeavePolicyDefaultsSeeder;
import org.tornotron.echno_backend.leave.LeavePolicyRepository;
import org.tornotron.echno_backend.organization.OrganizationDefaultsBackfill.Result;
import org.tornotron.echno_backend.organization.OrganizationOnboardingSeeder.Default;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The backfill for organizations created while new-organization seeding lost everything it wrote
 * (#1153): a kind of default is filled in only for an organization holding no row of that kind.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({OrganizationDefaultsBackfill.class, OrganizationOnboardingSeeder.class, ChartOfAccountsSeeder.class,
        CostCategorySeeder.class, FinanceSettingsService.class, LeavePolicyDefaultsSeeder.class,
        WorkCategorySeeder.class, AttendanceDefaultsSeeder.class, TenantEntityHelper.class, JpaAuditingConfig.class, StartupTaskState.class,
        TransactionRetryTemplate.class, TransactionalWorkRunner.class, OrganizationDefaultsBackfillIT.Metrics.class})
class OrganizationDefaultsBackfillIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class Metrics {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Autowired
    private OrganizationDefaultsBackfill backfill;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private LeavePolicyRepository leavePolicyRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** Committed, so removed again: other tests read some of these tables without an organization. */
    private final List<Long> created = new ArrayList<>();

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        jdbc.update("DELETE FROM startup_task_state WHERE name = ?", OrganizationDefaultsBackfill.NAME);
        for (Long organization : created) {
            for (String table : List.of("work_subcategory", "category", "cost_category", "accounts",
                    "finance_settings", "earned_leave_settings", "leave_policy", "attendance_settings", "shift_timing")) {
                jdbc.update("DELETE FROM " + table + " WHERE organization_id = ?", organization);
            }
            jdbc.update("DELETE FROM organization WHERE id = ?", organization);
        }
    }

    @Test
    void anOrganizationWithNoDefaultsGetsEveryKind() {
        Long organization = organizationWithNothing("Unseeded");

        Result result = backfill.backfill(List.of(organization));

        assertThat(result.failed()).isEmpty();
        assertThat(result.filled().get(organization)).containsExactly(Default.values());
        assertThat(rows("leave_policy", organization)).as("default leave types").isEqualTo(4);
        assertThat(jdbc.queryForList("SELECT leave_type_code FROM leave_policy WHERE organization_id = ? "
                + "AND carry_forward_limit = 0 ORDER BY leave_type_code", String.class, organization))
                .as("leave types that carry nothing over").containsExactly("CL", "ML", "PL");
        assertThat(rows("accounts", organization)).as("chart of accounts").isEqualTo(24);
        assertThat(rows("cost_category", organization)).as("cost categories").isEqualTo(5);
        assertThat(rows("finance_settings", organization)).as("finance settings").isEqualTo(1);
        assertThat(rows("category", organization)).as("work categories").isPositive();
        assertThat(rows("attendance_settings", organization)).as("attendance settings").isEqualTo(1);
        assertThat(rows("shift_timing", organization)).as("default shift").isEqualTo(1);
    }

    @Test
    void aKindTheOrganizationAlreadyHoldsAnyOfIsLeftAlone() {
        // An administrator who kept one leave type and deleted the defaults must not get them back.
        Long organization = organizationWithNothing("Partly configured");
        onlyLeaveType(organization, "CUSTOM");

        Result result = backfill.backfill(List.of(organization));

        assertThat(result.filled().get(organization)).doesNotContain(Default.LEAVE_POLICIES);
        assertThat(rows("leave_policy", organization)).as("only the organization's own leave type").isEqualTo(1);
        assertThat(rows("accounts", organization)).as("the missing chart is still filled in").isEqualTo(24);
    }

    @Test
    void aSecondRunFillsNothing() {
        Long organization = organizationWithNothing("Run twice");
        backfill.backfill(List.of(organization));

        Result again = backfill.backfill(List.of(organization));

        assertThat(again.filled()).isEmpty();
        assertThat(again.failed()).isEmpty();
        assertThat(rows("leave_policy", organization)).isEqualTo(4);
    }

    @Test
    void onceARunHasFinishedTheTaskDoesNothing() {
        Long organization = organizationWithNothing("After the backfill");
        jdbc.update("INSERT INTO startup_task_state (name, completed_at) VALUES (?, now())",
                OrganizationDefaultsBackfill.NAME);

        backfill.run();

        assertThat(rows("leave_policy", organization)).as("an organization emptied later stays empty").isZero();
    }

    private Long organizationWithNothing(String name) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            Organization organization = new Organization();
            organization.setOrganizationName(name + " " + System.nanoTime());
            organization.setOrganizationEmail("backfill." + System.nanoTime() + "@example.test");
            organization.setOrganizationAddress("");
            organization.setOrganizationPhone("");
            organization.setCreatedAt(LocalDateTime.now());
            organization.setIsActive(true);
            Long id = organizationRepository.save(organization).getId();
            created.add(id);
            return id;
        });
    }

    private void onlyLeaveType(Long organization, String code) {
        TenantContext.setCurrentOrgId(organization);
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                LeavePolicy policy = new LeavePolicy();
                policy.setOrganization(organizationRepository.getReferenceById(organization));
                policy.setLeaveTypeCode(code);
                policy.setLeaveTypeName("Custom Leave");
                policy.setAnnualQuota(3.0);
                policy.setIsActive(true);
                leavePolicyRepository.save(policy);
            });
        } finally {
            TenantContext.clear();
        }
    }

    private int rows(String table, Long organization) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE organization_id = ?",
                Integer.class, organization);
        return count == null ? 0 : count;
    }
}
