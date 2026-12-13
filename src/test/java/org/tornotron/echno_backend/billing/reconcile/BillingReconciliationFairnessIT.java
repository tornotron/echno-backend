package org.tornotron.echno_backend.billing.reconcile;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.BillingGateway;
import org.tornotron.echno_backend.billing.gateway.ProviderId;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.webhook.BillingReconciliationService;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #1122 against a real database: 201 subscriptions that stay PAST_DUE on every pass, at the
 * default per-pass cap of 200, plus one live subscription whose period has lapsed. The sweep
 * used to take the same first page of past-due rows every hour, so the lapsed row never got
 * an attempt. With the keyset rotation every seeded row is attempted within
 * ceil(stale rows / cap) passes, and no pass exceeds the cap.
 *
 * <p>The provider is a stub that changes nothing, so the overdue rows stay overdue pass after
 * pass, which is the starving case. Other tests may leave stale provider rows in the shared
 * database, so the bound is computed from what is actually stale when the test starts.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TenantScopedJobRunner.class, TransactionalWorkRunner.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BillingReconciliationFairnessIT extends AbstractIntegrationTest {

    private static final long ORG_BASE = 994_000L;
    private static final int OVERDUE = 201;
    private static final String PLAN = "reconcile-fairness-it";
    private static final String LAPSED = "sub_fair_it_lapsed";

    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private TenantScopedJobRunner tenantRunner;
    @Autowired private PlatformTransactionManager txManager;
    @PersistenceContext private EntityManager entityManager;

    private final BillingGateway gateway = mock(BillingGateway.class);
    private final BillingReconciliationService reconciliation = mock(BillingReconciliationService.class);
    private final ProviderCompensationService compensations = mock(ProviderCompensationService.class);
    private final BillingReconcileProperties properties = new BillingReconcileProperties();

    @BeforeEach
    void seed() {
        TenantContext.clear();
        when(gateway.isEnabled()).thenReturn(true);
        when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
        inCommittedTx(() -> {
            Plan plan = Plan.builder().code(PLAN).name(PLAN).isActive(true).build();
            entityManager.persist(plan);
            Instant now = Instant.now();
            // Seeded first so they hold the lowest ids, which is where the old first page started.
            for (int i = 0; i < OVERDUE; i++) {
                Subscription row = row(ORG_BASE + i, plan, "sub_fair_it_" + i, SubscriptionStatus.PAST_DUE, now);
                row.setPastDueSince(now.minus(2, ChronoUnit.DAYS));
                entityManager.persist(row);
            }
            entityManager.persist(row(ORG_BASE + OVERDUE, plan, LAPSED, SubscriptionStatus.ACTIVE, now));
            entityManager.flush();
        });
    }

    private static Subscription row(long organizationId, Plan plan, String externalId,
                                    SubscriptionStatus status, Instant now) {
        return Subscription.builder()
                .organizationId(organizationId).plan(plan)
                .provider(ProviderId.RAZORPAY).externalSubscriptionId(externalId)
                .status(status)
                .currentPeriodStart(now.minus(40, ChronoUnit.DAYS))
                .currentPeriodEnd(now.minus(10, ChronoUnit.DAYS))
                .build();
    }

    @AfterEach
    void cleanup() {
        inCommittedTx(() -> {
            entityManager.createNativeQuery("DELETE FROM billing_reconciliation_cursor").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM subscription WHERE organization_id BETWEEN "
                    + ORG_BASE + " AND " + (ORG_BASE + OVERDUE)).executeUpdate();
            entityManager.createNativeQuery("DELETE FROM plan WHERE code = '" + PLAN + "'").executeUpdate();
        });
        TenantContext.clear();
    }

    @Test
    void persistentlyOverdueRows_doNotStarveTheRest() {
        int cap = properties.getMaxPerRun();
        assertThat(cap).isEqualTo(200);


        int staleNow = inCommittedTx(() -> subscriptionRepository.findStaleProviderSubscriptionsAfter(
                ProviderId.RAZORPAY,
                List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.TRIALING, SubscriptionStatus.PAST_DUE),
                Instant.now(), Instant.now().minus(60, ChronoUnit.MINUTES), Instant.now().minus(14, ChronoUnit.DAYS),
                Long.MIN_VALUE, PageRequest.of(0, 100_000)).size());
        assertThat(staleNow).isGreaterThanOrEqualTo(OVERDUE + 1);
        int bound = (staleNow + cap - 1) / cap;

        Set<String> attempted = new HashSet<>();
        when(reconciliation.reconcile(anyString())).thenAnswer(call -> {
            attempted.add(call.getArgument(0));
            return "unchanged";
        });

        for (int pass = 0; pass < bound; pass++) {
            // Simulate a fresh process on every pass.
            BillingReconciliationSweep sweep = new BillingReconciliationSweep(gateway, subscriptionRepository,
                reconciliation, tenantRunner, properties, compensations);
            BillingReconciliationSweep.Summary summary = sweep.runPass();
            assertThat(summary.reconciled() + summary.failed()).isLessThanOrEqualTo(cap);
        }

        assertThat(attempted).as("the lapsed live row gets a turn despite 201 rows that stay overdue")
                .contains(LAPSED);
        for (int i = 0; i < OVERDUE; i++) {
            assertThat(attempted).contains("sub_fair_it_" + i);
        }
    }

    private void inCommittedTx(Runnable work) {
        inCommittedTx((Supplier<Void>) () -> {
            work.run();
            return null;
        });
    }

    private <T> T inCommittedTx(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }
}
