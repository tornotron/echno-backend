package org.tornotron.echno_backend.organization;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.startup.StartupTask;
import org.tornotron.echno_backend.common.startup.StartupTaskState;
import org.tornotron.echno_backend.organization.OrganizationOnboardingSeeder.Default;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives the organizations created while new-organization seeding was broken the defaults they never
 * got. From b6e2f63a (28 Aug 2026) until 3da921b8 the seeding ran in an after-commit callback that
 * joined the already committed transaction, so nothing it wrote was kept: those organizations have
 * no chart of accounts, cost categories, finance settings, leave types or work categories.
 *
 * <p>For each organization it seeds a kind of default only when the organization holds no row of
 * that kind at all. An organization with some rows of a kind has been seeded, or set up by hand,
 * and is left alone, so a default leave type an administrator deleted does not come back.
 *
 * <p>It runs until one run finishes with nothing failed, and then never again: from then on a new
 * organization is seeded when it is created, and an organization that later empties a kind on
 * purpose keeps it empty. A run with a failure throws, so it is not recorded as finished and the
 * next boot tries again. Each organization and kind is its own transaction, which checks for rows
 * and seeds in one go. Replicas starting together are kept apart by the startup task lock;
 * underneath it CockroachDB's serializable isolation makes a concurrent writer to the same kind
 * retry, and the retry finds the rows and skips. Cost categories wait for a chart that failed in
 * the same run, since they map to its accounts.
 */
@Slf4j
@Component
@Order(OrganizationDefaultsBackfill.ORDER)
public class OrganizationDefaultsBackfill implements StartupTask {

    public static final String NAME = "organization-defaults-backfill";
    static final int ORDER = 600;

    /** The table each kind lives in, every one keyed by {@code organization_id}. */
    private static final Map<Default, String> TABLES = new EnumMap<>(Map.of(
            Default.CHART_OF_ACCOUNTS, "accounts",
            Default.COST_CATEGORIES, "cost_category",
            Default.FINANCE_SETTINGS, "finance_settings",
            Default.LEAVE_POLICIES, "leave_policy",
            Default.WORK_CATEGORIES, "category",
            Default.ATTENDANCE_SETTINGS, "attendance_settings"));

    /** What a run did: per organization, the kinds it filled, and the ones that failed. */
    public record Result(Map<Long, List<Default>> filled, Map<Long, List<Default>> failed) {}

    private final JdbcTemplate jdbc;
    private final TransactionRetryTemplate transactions;
    private final OrganizationOnboardingSeeder seeder;
    private final StartupTaskState state;

    public OrganizationDefaultsBackfill(JdbcTemplate jdbc, TransactionRetryTemplate transactions,
                                        OrganizationOnboardingSeeder seeder, StartupTaskState state) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.seeder = seeder;
        this.state = state;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void run() {
        if (state.hasCompleted(NAME)) {
            return;
        }
        Result result = backfillAll();
        result.filled().forEach((organization, kinds) ->
                log.info("Filled in the missing defaults of organization {}: {}", organization, labels(kinds)));
        log.info("Organization defaults backfill filled in {} organizations", result.filled().size());
        if (!result.failed().isEmpty()) {
            throw new IllegalStateException("Defaults not filled in for organizations " + result.failed());
        }
    }

    /** Fills in every organization's missing kinds of default. */
    public Result backfillAll() {
        return backfill(jdbc.queryForList("SELECT id FROM organization ORDER BY id", Long.class));
    }

    /** {@link #backfillAll} for the named organizations only. */
    public Result backfill(List<Long> organizations) {
        return backfill(organizations, List.of(Default.values()));
    }

    /** {@link #backfillAll} for the named organizations and kinds only, the kinds in the order given. */
    Result backfill(List<Long> organizations, List<Default> kinds) {
        Map<Long, List<Default>> filled = new LinkedHashMap<>();
        Map<Long, List<Default>> failed = new LinkedHashMap<>();
        for (Long organization : organizations) {
            for (Default kind : kinds) {
                List<Default> failedHere = failed.getOrDefault(organization, List.of());
                if (kind == Default.COST_CATEGORIES && failedHere.contains(Default.CHART_OF_ACCOUNTS)) {
                    // The heads map to the chart's expense accounts by code. Seeded without the
                    // chart they would be saved unmapped, and the next run would find them and skip.
                    failed.computeIfAbsent(organization, id -> new ArrayList<>()).add(kind);
                    continue;
                }
                try {
                    if (seedIfEmpty(organization, kind)) {
                        filled.computeIfAbsent(organization, id -> new ArrayList<>()).add(kind);
                    }
                } catch (RuntimeException e) {
                    failed.computeIfAbsent(organization, id -> new ArrayList<>()).add(kind);
                    log.error("Could not fill in the {} of organization {}", kind.label(), organization, e);
                }
            }
        }
        return new Result(filled, failed);
    }

    /**
     * Seeds one kind if the organization holds no row of it, deciding that in the transaction that
     * does the inserts, so a row an administrator adds meanwhile either is seen or makes the
     * transaction retry and then be seen. The tenant context is set before the transaction starts,
     * so the seeders see only this organization, and the caller's context is put back afterwards.
     *
     * @return whether it seeded.
     */
    private boolean seedIfEmpty(Long organization, Default kind) {
        Long previous = TenantContext.getCurrentOrgId();
        TenantContext.setCurrentOrgId(organization);
        try {
            return transactions.execute(NAME, () -> {
                if (holdsAny(organization, kind)) {
                    return false;
                }
                seeder.seedOne(kind);
                return true;
            });
        } finally {
            TenantContext.setCurrentOrgId(previous);
        }
    }

    private boolean holdsAny(Long organization, Default kind) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM " + TABLES.get(kind) + " WHERE organization_id = ?)",
                Boolean.class, organization));
    }

    private static List<String> labels(List<Default> kinds) {
        return kinds.stream().map(Default::label).toList();
    }
}
