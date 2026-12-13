package org.tornotron.echno_backend.billing.reconcile;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.BillingGateway;
import org.tornotron.echno_backend.billing.gateway.BillingGatewayException;
import org.tornotron.echno_backend.billing.gateway.ProviderId;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.webhook.BillingReconciliationService;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * What the reconciliation sweep does with a provider, without one, and when one organization
 * fails: it is a no-op with provider none, runs each stale row pinned to its own organization,
 * and a failing row costs the others nothing. Also covers #1122: rows that stay stale on
 * every pass cannot starve the rows behind them.
 */
@ExtendWith(MockitoExtension.class)
class BillingReconciliationSweepTest {

    @Mock
    private BillingGateway gateway;
    @Mock
    private SubscriptionRepository subscriptions;
    @Mock
    private BillingReconciliationService reconciliation;
    @Mock
    private ProviderCompensationService compensations;

    private BillingReconciliationSweep sweep;

    @BeforeEach
    void setUp() {
        sweep = new BillingReconciliationSweep(gateway, subscriptions, reconciliation,
                new TenantScopedJobRunner(new TransactionalWorkRunner()), new BillingReconcileProperties(), compensations);
    }

    private static Subscription stale(Long id, Long orgId, String externalId) {
        return Subscription.builder().id(id).organizationId(orgId).provider(ProviderId.RAZORPAY)
                .externalSubscriptionId(externalId).status(SubscriptionStatus.ACTIVE)
                .plan(Plan.builder().id(1L).code("pro").build())
                .currentPeriodStart(Instant.now().minus(40, ChronoUnit.DAYS))
                .currentPeriodEnd(Instant.now().minus(10, ChronoUnit.DAYS)).build();
    }

    @Test
    void providerNone_isANoOp() {
        when(gateway.isEnabled()).thenReturn(false);

        BillingReconciliationSweep.Summary summary = sweep.runPass();

        assertThat(summary).isEqualTo(BillingReconciliationSweep.Summary.NONE);
        verifyNoInteractions(subscriptions, reconciliation);
    }

    @Test
    void runsEachStaleRowPinnedToItsOrganization_thenRetriesTheInbox() {
        when(gateway.isEnabled()).thenReturn(true);
        when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
        when(subscriptions.findStaleProviderSubscriptionsAfter(eq(ProviderId.RAZORPAY), anyList(), any(), any(), any(), eq(Long.MIN_VALUE), eq(PageRequest.of(0, 200))))
                .thenReturn(List.of(stale(1L, 10L, "sub_a"), stale(2L, 20L, "sub_b"), stale(3L, 10L, "sub_c")));
        List<Long> tenantsSeen = new ArrayList<>();
        when(reconciliation.reconcile(anyString())).thenAnswer(call -> {
            tenantsSeen.add(TenantContext.getCurrentOrgId());
            return "ACTIVE -> ACTIVE";
        });
        when(reconciliation.retryPending(anyInt())).thenReturn(4);
        when(compensations.retryDue(anyInt())).thenReturn(1);

        BillingReconciliationSweep.Summary summary = sweep.runPass();

        assertThat(summary).isEqualTo(new BillingReconciliationSweep.Summary(2, 3, 0, 4, 1));
        verify(compensations).retryDue(100);
        verify(reconciliation).reconcile("sub_a");
        verify(reconciliation).reconcile("sub_b");
        verify(reconciliation).reconcile("sub_c");
        assertThat(tenantsSeen).containsExactly(10L, 10L, 20L);
        verify(reconciliation).retryPending(100);
        assertThat(TenantContext.getCurrentOrgId()).isNull();
    }

    @Test
    void oneFailingRow_doesNotStopThePass() {
        when(gateway.isEnabled()).thenReturn(true);
        when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
        when(subscriptions.findStaleProviderSubscriptionsAfter(eq(ProviderId.RAZORPAY), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(stale(1L, 10L, "sub_a"), stale(2L, 20L, "sub_b")));
        when(reconciliation.reconcile("sub_a")).thenThrow(new BillingGatewayException("provider 503"));
        when(reconciliation.reconcile("sub_b")).thenReturn("PAST_DUE -> ACTIVE");

        BillingReconciliationSweep.Summary summary = sweep.runPass();

        assertThat(summary.reconciled()).isEqualTo(1);
        assertThat(summary.failed()).isEqualTo(1);
        verify(reconciliation).reconcile("sub_b");
    }

    @Test
    void capsTheRowsOnePassFetches_inTheQuery() {
        BillingReconcileProperties properties = new BillingReconcileProperties();
        properties.setMaxPerRun(1);
        sweep = new BillingReconciliationSweep(gateway, subscriptions, reconciliation, new TenantScopedJobRunner(new TransactionalWorkRunner()), properties, compensations);
        when(gateway.isEnabled()).thenReturn(true);
        when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
        when(subscriptions.findStaleProviderSubscriptionsAfter(eq(ProviderId.RAZORPAY), anyList(), any(), any(), any(), eq(Long.MIN_VALUE), eq(PageRequest.of(0, 1))))
                .thenReturn(List.of(stale(1L, 10L, "sub_a")));
        when(reconciliation.reconcile("sub_a")).thenReturn("ok");

        sweep.runPass();

        verify(reconciliation).reconcile("sub_a");
        verify(reconciliation, never()).reconcile("sub_b");
    }

    /**
     * Stands in for the keyset query over a fixed stale set: the rows above {@code afterId} in
     * id order, at most a page of them. Each row stays stale whatever the pass does, which is
     * the persistently overdue case.
     */
    private void staleSetIs(List<Subscription> rows) {
        List<Subscription> sorted = rows.stream().sorted(Comparator.comparing(Subscription::getId)).toList();
        when(gateway.isEnabled()).thenReturn(true);
        when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
        var position = new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE);
        when(subscriptions.reconciliationPosition("RAZORPAY")).thenAnswer(call -> java.util.Optional.of(position.get()));
        org.mockito.Mockito.lenient().when(subscriptions.advanceReconciliation(eq("RAZORPAY"), anyLong(), anyLong()))
                .thenAnswer(call -> position.compareAndSet(call.getArgument(1), call.getArgument(2)) ? 1 : 0);
        when(subscriptions.findStaleProviderSubscriptionsAfter(eq(ProviderId.RAZORPAY), anyList(), any(), any(), any(), anyLong(), any()))
                .thenAnswer(call -> {
                    long after = call.getArgument(5);
                    Pageable page = call.getArgument(6);
                    return sorted.stream().filter(r -> r.getId() > after).limit(page.getPageSize()).toList();
                });
    }

    private static Subscription pastDue(long id) {
        Subscription row = stale(id, 1_000L + id, "sub_pd_" + id);
        row.setStatus(SubscriptionStatus.PAST_DUE);
        return row;
    }

    private Set<String> attemptedOver(int passes) {
        Set<String> attempted = new HashSet<>();
        when(reconciliation.reconcile(anyString())).thenAnswer(call -> {
            attempted.add(call.getArgument(0));
            return "unchanged";
        });
        for (int i = 0; i < passes; i++) {
            sweep.runPass();
        }
        return attempted;
    }

    /**
     * The #1122 scenario: 201 subscriptions stay PAST_DUE pass after pass, at the default cap
     * of 200, plus one live subscription whose period lapsed and needs its renewal repaired.
     * The first page used to be all past-due rows on every pass, so the lapsed one never got a
     * turn. Every row now gets one within ceil(202 / 200) = 2 passes.
     */
    @Test
    void persistentlyOverdueRows_doNotStarveALapsedLiveRow() {
        List<Subscription> rows = new ArrayList<>(LongStream.rangeClosed(1, 201).mapToObj(BillingReconciliationSweepTest::pastDue).toList());
        rows.add(stale(202L, 9_999L, "sub_lapsed"));
        staleSetIs(rows);

        Set<String> attempted = attemptedOver(2);

        assertThat(attempted).contains("sub_lapsed");
        assertThat(attempted).hasSize(202);
    }

    /** The per-pass cap still holds while the cursor rotates, and no row is taken twice in one pass. */
    @Test
    void eachPassTakesAtMostTheCap_andNoRowTwice() {
        BillingReconcileProperties properties = new BillingReconcileProperties();
        properties.setMaxPerRun(3);
        sweep = new BillingReconciliationSweep(gateway, subscriptions, reconciliation,
                new TenantScopedJobRunner(new TransactionalWorkRunner()), properties, compensations);
        staleSetIs(LongStream.rangeClosed(1, 5).mapToObj(BillingReconciliationSweepTest::pastDue).toList());
        List<List<String>> passes = new ArrayList<>();
        AtomicReference<List<String>> current = new AtomicReference<>();
        when(reconciliation.reconcile(anyString())).thenAnswer(call -> {
            current.get().add(call.getArgument(0));
            return "unchanged";
        });

        for (int i = 0; i < 4; i++) {
            current.set(new ArrayList<>());
            sweep.runPass();
            passes.add(current.get());
        }

        for (List<String> pass : passes) {
            assertThat(pass).hasSizeLessThanOrEqualTo(3);
            assertThat(new LinkedHashSet<>(pass)).hasSameSizeAs(pass);
        }
        // 1-3, then 4-5 and wrap to 1, then 2-4, then 5 and wrap to 1-2.
        assertThat(passes.get(0)).containsExactlyInAnyOrder("sub_pd_1", "sub_pd_2", "sub_pd_3");
        assertThat(passes.get(1)).containsExactlyInAnyOrder("sub_pd_4", "sub_pd_5", "sub_pd_1");
        assertThat(passes.get(2)).containsExactlyInAnyOrder("sub_pd_2", "sub_pd_3", "sub_pd_4");
        assertThat(passes.get(3)).containsExactlyInAnyOrder("sub_pd_5", "sub_pd_1", "sub_pd_2");
    }

    /** A stale set smaller than the cap is taken whole on every pass. */
    @Test
    void aSmallStaleSet_isTakenWholeEveryPass() {
        staleSetIs(LongStream.rangeClosed(1, 3).mapToObj(BillingReconciliationSweepTest::pastDue).toList());
        List<String> attempted = new ArrayList<>();
        when(reconciliation.reconcile(anyString())).thenAnswer(call -> {
            attempted.add(call.getArgument(0));
            return "unchanged";
        });

        sweep.runPass();
        sweep.runPass();

        assertThat(attempted).hasSize(6);
        assertThat(new HashSet<>(attempted)).hasSize(3);
    }

    /** With nothing stale a pass takes nothing. */
    @Test
    void anEmptyStaleSet_resetsTheWalk() {
        staleSetIs(List.of());

        BillingReconciliationSweep.Summary summary = sweep.runPass();

        assertThat(summary.reconciled()).isZero();
        verify(reconciliation, never()).reconcile(anyString());
    }
}
