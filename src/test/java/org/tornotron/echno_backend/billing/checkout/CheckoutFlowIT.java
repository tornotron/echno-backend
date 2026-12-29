package org.tornotron.echno_backend.billing.checkout;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.tornotron.echno_backend.billing.reconcile.ProviderCompensationService;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.components.SubscriptionCache;
import org.tornotron.echno_backend.billing.dto.BillingEventSummaryDto;
import org.tornotron.echno_backend.billing.dto.CheckoutSessionCreateDto;
import org.tornotron.echno_backend.billing.dto.CheckoutSessionDto;
import org.tornotron.echno_backend.billing.dto.SubscriptionDto;
import org.tornotron.echno_backend.billing.dto.VerifyCheckoutDto;
import org.tornotron.echno_backend.billing.entitlement.BillingModuleEntitlementResolver;
import org.tornotron.echno_backend.billing.entitlement.EntitlementPolicy;
import org.tornotron.echno_backend.billing.entitlement.PastDueGracePolicy;
import org.tornotron.echno_backend.billing.enums.BillingPeriod;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.BillingEvent;
import org.tornotron.echno_backend.billing.gateway.BillingEventStatus;
import org.tornotron.echno_backend.billing.gateway.BillingGateway;
import org.tornotron.echno_backend.billing.gateway.BillingGatewayProperties;
import org.tornotron.echno_backend.billing.gateway.MandatePolicy;
import org.tornotron.echno_backend.billing.gateway.NormalizedEventType;
import org.tornotron.echno_backend.billing.gateway.NormalizedSubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.ProviderId;
import org.tornotron.echno_backend.billing.gateway.dto.GatewayCustomer;
import org.tornotron.echno_backend.billing.gateway.dto.GatewayPlanRef;
import org.tornotron.echno_backend.billing.gateway.dto.GatewaySubscription;
import org.tornotron.echno_backend.billing.gateway.dto.NormalizedBillingEvent;
import org.tornotron.echno_backend.billing.repositories.BillingEventRepository;
import org.tornotron.echno_backend.billing.repositories.CheckoutSessionRepository;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.services.SubscriptionService;
import org.tornotron.echno_backend.billing.webhook.EntitlementProjection;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.tornotron.echno_backend.billing.gateway.dto.CreateSubscriptionCommand;
import static org.mockito.ArgumentMatchers.any;

/**
 * The checkout path against CockroachDB with the port stubbed: a session writes its row and
 * an INCOMPLETE projection row, verify activates that row through the projection and stays
 * idempotent, a webhook that activated first is left alone, and the history page never
 * shows another organization's events.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CheckoutService.class, ProviderCompensationService.class, EntitlementProjection.class, SubscriptionService.class, SubscriptionCache.class,
        TenantScopedJobRunner.class, TransactionalWorkRunner.class, EntitlementPolicy.class, PastDueGracePolicy.class,
        BillingModuleEntitlementResolver.class,
        CheckoutFlowIT.GatewayConfig.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CheckoutFlowIT extends AbstractIntegrationTest {

    static final String PLAN = "checkout-it-pro";
    static final String TRIAL_PLAN = "checkout-it-trial";
    static final String SUB = "sub_checkout_it_1";

    @TestConfiguration
    static class GatewayConfig {
        @Bean
        BillingGatewayProperties billingGatewayProperties() {
            return new BillingGatewayProperties();
        }

        @Bean
        MandatePolicy mandatePolicy() {
            return new MandatePolicy(MandatePolicy.DEFAULT_AFA_CAP_PAISE);
        }

        @Bean
        BillingGateway billingGateway() {
            BillingGateway gateway = Mockito.mock(BillingGateway.class);
            Mockito.when(gateway.isEnabled()).thenReturn(true);
            Mockito.when(gateway.providerId()).thenReturn(ProviderId.RAZORPAY);
            Mockito.when(gateway.publicKeyId()).thenReturn("rzp_test_it");
            Mockito.when(gateway.ensureCustomer(any())).thenAnswer(inv -> new GatewayCustomer(1L, "cust_it"));
            Mockito.when(gateway.ensurePlan(any(), any())).thenReturn(new GatewayPlanRef(PLAN, BillingPeriod.MONTHLY, "plan_it"));
            Mockito.when(gateway.createSubscription(any())).thenReturn(new GatewaySubscription(SUB, "plan_it", "cust_it",
                    NormalizedSubscriptionStatus.CREATED, null, null, null, null, "https://rzp.io/i/it"));
            Mockito.when(gateway.verifyCheckoutSignature(any())).thenReturn(true);
            return gateway;
        }
    }

    @Autowired private CheckoutService checkout;
    @Autowired private BillingGateway gateway;
    @Autowired private EntitlementProjection projection;
    @Autowired private SubscriptionRepository subscriptions;
    @Autowired private CheckoutSessionRepository sessions;
    @Autowired private BillingEventRepository events;
    @Autowired private OrganizationRepository organizations;
    @Autowired private SubscriptionCache cache;
    @Autowired private PlatformTransactionManager txManager;
    @PersistenceContext private EntityManager entityManager;

    private Long orgA;
    private Long orgB;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        cache.evictAll();
        inCommittedTx(() -> {
            orgA = organizations.save(organization("checkout-it-a-")).getId();
            orgB = organizations.save(organization("checkout-it-b-")).getId();
            if (entityManager.createQuery("SELECT p FROM Plan p WHERE p.code = :code").setParameter("code", PLAN)
                    .getResultList().isEmpty()) {
                entityManager.persist(Plan.builder().code(PLAN).name("Checkout IT Pro").monthlyPrice(new BigDecimal("4999.00"))
                        .annualPrice(new BigDecimal("49990.00")).isActive(true).isPublic(true).build());
            }
            if (entityManager.createQuery("SELECT p FROM Plan p WHERE p.code = :code").setParameter("code", TRIAL_PLAN)
                    .getResultList().isEmpty()) {
                entityManager.persist(Plan.builder().code(TRIAL_PLAN).name("Checkout IT Trial").monthlyPrice(new BigDecimal("999.00"))
                        .annualPrice(new BigDecimal("9990.00")).trialDays(14).isActive(true).isPublic(true).build());
            }
            entityManager.flush();
        });
        TenantContext.setCurrentOrgId(orgA);
    }

    private static Organization organization(String prefix) {
        Organization organization = new Organization();
        organization.setOrganizationName(prefix + System.nanoTime());
        organization.setOrganizationAddress("1 Test Lane");
        organization.setOrganizationEmail(prefix + "billing@example.com");
        organization.setOrganizationPhone("+910000000000");
        return organization;
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        cache.evictAll();
        inCommittedTx(() -> {
            for (Long org : List.of(orgA, orgB)) {
                entityManager.createNativeQuery("DELETE FROM billing_event WHERE organization_id = " + org).executeUpdate();
                entityManager.createNativeQuery("DELETE FROM checkout_session WHERE organization_id = " + org).executeUpdate();
                entityManager.createNativeQuery("DELETE FROM subscription WHERE organization_id = " + org).executeUpdate();
                entityManager.createNativeQuery("DELETE FROM organization WHERE id = " + org).executeUpdate();
            }
        });
    }

    @Test
    void twoConcurrentCheckoutsForOneOrganizationReachTheProviderOnce() throws Exception {
        Mockito.clearInvocations(gateway);
        CountDownLatch insideProvider = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        GatewaySubscription answer = new GatewaySubscription(SUB, "plan_it", "cust_it",
                NormalizedSubscriptionStatus.CREATED, null, null, null, null, "https://rzp.io/i/it");
        Mockito.when(gateway.createSubscription(any())).thenAnswer(inv -> {
            insideProvider.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).as("test released the provider call").isTrue();
            return answer;
        });
        CheckoutSessionCreateDto request = CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<CheckoutSessionDto> first = executor.submit(() -> {
                TenantContext.setCurrentOrgId(orgA);
                try {
                    return checkout.createSession(orgA, null, request);
                } finally {
                    TenantContext.clear();
                }
            });
            assertThat(insideProvider.await(20, TimeUnit.SECONDS)).as("first checkout reached the provider").isTrue();

            // the second checkout arrives while the first is still at the provider
            assertThatThrownBy(() -> checkout.createSession(orgA, null, request))
                    .isInstanceOf(DuplicateResourceException.class)
                    .hasMessageContaining("already being opened");

            release.countDown();
            CheckoutSessionDto opened = first.get(20, TimeUnit.SECONDS);
            assertThat(opened.getProviderSubscriptionId()).isEqualTo(SUB);
        } finally {
            release.countDown();
            executor.shutdownNow();
            Mockito.when(gateway.createSubscription(any())).thenReturn(answer);
        }

        Mockito.verify(gateway, Mockito.times(1)).createSubscription(any());
        @SuppressWarnings("unchecked")
        List<String> statuses = entityManager.createNativeQuery(
                "SELECT status FROM checkout_session WHERE organization_id = " + orgA).getResultList();
        assertThat(statuses).containsExactly("OPEN");

        // once the first is OPEN, a retry of the second reuses it instead of opening another
        CheckoutSessionDto reused = checkout.createSession(orgA, null, request);
        assertThat(reused.getProviderSubscriptionId()).isEqualTo(SUB);
        Mockito.verify(gateway, Mockito.times(1)).createSubscription(any());
    }

    @Test
    void theDatabaseRefusesASecondRowForOneProviderSubscription() {
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build());
        Instant now = Instant.now();
        assertThatThrownBy(() -> inCommittedTx(() -> {
            Plan plan = (Plan) entityManager.createQuery("SELECT p FROM Plan p WHERE p.code = :code").setParameter("code", PLAN).getSingleResult();
            entityManager.persist(Subscription.builder().organizationId(orgA).plan(plan).provider(ProviderId.RAZORPAY)
                    .externalSubscriptionId(SUB).status(SubscriptionStatus.INCOMPLETE)
                    .currentPeriodStart(now).currentPeriodEnd(now.plus(30, ChronoUnit.DAYS)).build());
            entityManager.flush();
        })).hasMessageContaining("uk_subscription_provider_external");
        assertThat(inCommittedTx(() -> subscriptions.findByOrganizationIdOrderByCreatedAtDescIdDesc(orgA))).hasSize(1);
    }

    @Test
    void aSessionExpiresWithTheCheckoutWindowAndTheProviderIsToldTheSame() {
        CheckoutSessionDto session = checkout.createSession(orgA, null,
                CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build());
        assertThat(session.getExpiresAt()).isBetween(Instant.now().plus(25, ChronoUnit.MINUTES), Instant.now().plus(35, ChronoUnit.MINUTES));
        org.mockito.ArgumentCaptor<CreateSubscriptionCommand> cmd = org.mockito.ArgumentCaptor.forClass(CreateSubscriptionCommand.class);
        Mockito.verify(gateway, Mockito.atLeastOnce()).createSubscription(cmd.capture());
        assertThat(cmd.getValue().expireBy()).isAfter(session.getExpiresAt());
    }

    @Test
    void aSessionThenVerifyActivatesOnceAndStaysIdempotent() {
        CheckoutSessionDto session = checkout.createSession(orgA, null,
                CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build());

        assertThat(session.getProviderSubscriptionId()).isEqualTo(SUB);
        assertThat(session.getKeyId()).isEqualTo("rzp_test_it");
        CheckoutSession stored = inCommittedTx(() -> sessions.findById(session.getId()).orElseThrow());
        assertThat(stored.getStatus()).isEqualTo(CheckoutSessionStatus.OPEN);
        Subscription pending = projected();
        assertThat(pending.getStatus()).isEqualTo(SubscriptionStatus.INCOMPLETE);
        assertThat(pending.getOrganizationId()).isEqualTo(orgA);

        SubscriptionDto first = checkout.verify(orgA, verifyDto());
        assertThat(first.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(first.getProvider()).isEqualTo("RAZORPAY");
        assertThat(first.getProviderSubscriptionId()).isEqualTo(SUB);

        SubscriptionDto second = checkout.verify(orgA, verifyDto());
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(inCommittedTx(() -> subscriptions.findByOrganizationIdOrderByCreatedAtDescIdDesc(orgA))).hasSize(1);
        CheckoutSession verified = inCommittedTx(() -> sessions.findById(session.getId()).orElseThrow());
        assertThat(verified.getStatus()).isEqualTo(CheckoutSessionStatus.VERIFIED);
        assertThat(verified.getSubscriptionId()).isEqualTo(first.getId());
        assertThat(verified.getProviderPaymentId()).isEqualTo("pay_it_1");
    }

    @Test
    void aWebhookThatActivatedFirstIsLeftAloneByVerify() {
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build());
        Instant periodStart = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        Instant periodEnd = Instant.now().plus(45, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        projection.apply(orgA, new NormalizedBillingEvent(ProviderId.RAZORPAY, "evt_it_activated", NormalizedEventType.SUBSCRIPTION_ACTIVATED,
                Instant.now(), orgA, SUB, "cust_it", "plan_it", PLAN,
                new GatewaySubscription(SUB, "plan_it", "cust_it", NormalizedSubscriptionStatus.ACTIVE, periodStart, periodEnd, null, null, null),
                null, null, null, null));
        assertThat(projected().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);

        SubscriptionDto dto = checkout.verify(orgA, verifyDto());

        assertThat(dto.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        Subscription row = projected();
        assertThat(row.getCurrentPeriodEnd()).as("the webhook's period is kept").isEqualTo(periodEnd);
        assertThat(inCommittedTx(() -> subscriptions.findByOrganizationIdOrderByCreatedAtDescIdDesc(orgA))).hasSize(1);
    }

    @Test
    void aTrialAuthorizedByVerifyFirstThenTheWebhookEndsTrialingAtTheFirstCharge() {
        Instant firstCharge = Instant.now().plus(14, ChronoUnit.DAYS).minus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(TRIAL_PLAN).billingPeriod(BillingPeriod.MONTHLY).build());

        assertThat(checkout.verify(orgA, verifyDto()).getStatus()).isEqualTo(SubscriptionStatus.TRIALING);
        projection.apply(orgA, authenticated("evt_it_auth_after_verify", firstCharge));

        assertTrialUntil(firstCharge);
    }

    @Test
    void aTrialAuthorizedByTheWebhookFirstThenVerifyEndsTheSame() {
        Instant firstCharge = Instant.now().plus(14, ChronoUnit.DAYS).minus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(TRIAL_PLAN).billingPeriod(BillingPeriod.MONTHLY).build());

        projection.apply(orgA, authenticated("evt_it_auth_before_verify", firstCharge));
        assertTrialUntil(firstCharge);

        assertThat(checkout.verify(orgA, verifyDto()).getStatus()).isEqualTo(SubscriptionStatus.TRIALING);
        assertTrialUntil(firstCharge);
    }

    @Test
    void aReplayedTrialAuthorizationNeitherChangesTheTrialNorUndoesTheFirstCharge() {
        Instant firstCharge = Instant.now().plus(14, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(TRIAL_PLAN).billingPeriod(BillingPeriod.MONTHLY).build());
        projection.apply(orgA, authenticated("evt_it_auth", firstCharge));
        checkout.verify(orgA, verifyDto());

        projection.apply(orgA, authenticated("evt_it_auth", firstCharge));
        assertTrialUntil(firstCharge);

        Instant cycleEnd = firstCharge.plus(30, ChronoUnit.DAYS);
        projection.apply(orgA, new NormalizedBillingEvent(ProviderId.RAZORPAY, "evt_it_first_charge", NormalizedEventType.SUBSCRIPTION_ACTIVATED,
                Instant.now(), orgA, SUB, "cust_it", null, TRIAL_PLAN,
                new GatewaySubscription(SUB, null, "cust_it", NormalizedSubscriptionStatus.ACTIVE, firstCharge, cycleEnd, cycleEnd, null, null),
                null, null, null, null));
        assertThat(projected().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);

        projection.apply(orgA, authenticated("evt_it_auth", firstCharge));
        Subscription row = projected();
        assertThat(row.getStatus()).as("a charged row never goes back to a trial").isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(row.getCurrentPeriodEnd()).isEqualTo(cycleEnd);
    }

    @Test
    void anAuthorizationOnAPlanWithoutATrialIsActive() {
        Instant firstCharge = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(PLAN).billingPeriod(BillingPeriod.MONTHLY).build());

        projection.apply(orgA, authenticated("evt_it_auth_no_trial", firstCharge));

        assertThat(projected().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(projected().getCurrentPeriodEnd()).isEqualTo(firstCharge);
    }

    @Test
    void aCheckoutAfterACancelledTrialAuthorizedByVerifyFirstGetsNoSecondTrial() {
        earlierSubscription("sub_checkout_it_old_trial", SubscriptionStatus.CANCELED, true);

        assertThat(trialDaysSentForTrialPlanCheckout()).as("trial days sent to the provider").isZero();
        assertThat(checkout.verify(orgA, verifyDto()).getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        projection.apply(orgA, authenticated("evt_it_repeat_auth_after_verify", Instant.now().plus(30, ChronoUnit.DAYS)));

        Subscription row = projected();
        assertThat(row.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(row.getTrialStart()).isNull();
    }

    @Test
    void aCheckoutAfterACancelledTrialAuthorizedByTheWebhookFirstGetsNoSecondTrial() {
        earlierSubscription("sub_checkout_it_old_trial", SubscriptionStatus.CANCELED, true);

        assertThat(trialDaysSentForTrialPlanCheckout()).as("trial days sent to the provider").isZero();
        projection.apply(orgA, authenticated("evt_it_repeat_auth_before_verify", Instant.now().plus(30, ChronoUnit.DAYS)));
        assertThat(projected().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);

        assertThat(checkout.verify(orgA, verifyDto()).getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(projected().getTrialStart()).isNull();
    }

    @Test
    void anEarlierPaidProviderSubscriptionAlsoUsesUpTheTrial() {
        earlierSubscription("sub_checkout_it_old_paid", SubscriptionStatus.CANCELED, false);

        assertThat(trialDaysSentForTrialPlanCheckout()).isZero();
    }

    @Test
    void anAbandonedEarlierCheckoutLeavesTheTrialIntact() {
        earlierSubscription("sub_checkout_it_abandoned", SubscriptionStatus.INCOMPLETE_EXPIRED, false);

        assertThat(trialDaysSentForTrialPlanCheckout()).isEqualTo(14);
        assertThat(checkout.verify(orgA, verifyDto()).getStatus()).isEqualTo(SubscriptionStatus.TRIALING);
    }

    @Test
    void aTrialGrantedAtCheckoutIsKeptWhenAnotherCheckoutUsesTheTrialFirst() {
        assertThat(trialDaysSentForTrialPlanCheckout()).isEqualTo(14);
        assertThat(projected().getTrialEnd()).as("the planned trial is kept on the INCOMPLETE row").isNotNull();
        assertThat(projected().getTrialStart()).isNull();
        // A second checkout, opened side by side, activated its own trial in the meantime.
        earlierSubscription("sub_checkout_it_side_by_side", SubscriptionStatus.TRIALING, true);

        assertThat(checkout.verify(orgA, verifyDto()).getStatus())
                .as("the provider subscription carries a trial, so the row follows it")
                .isEqualTo(SubscriptionStatus.TRIALING);
    }

    /** A row of orgA's history on the trial plan, ended, with or without a trial stamped on it. */
    private void earlierSubscription(String externalId, SubscriptionStatus status, boolean hadTrial) {
        Instant start = Instant.now().minus(40, ChronoUnit.DAYS);
        inCommittedTx(() -> {
            Plan plan = (Plan) entityManager.createQuery("SELECT p FROM Plan p WHERE p.code = :code")
                    .setParameter("code", TRIAL_PLAN).getSingleResult();
            entityManager.persist(Subscription.builder().organizationId(orgA).plan(plan).provider(ProviderId.RAZORPAY)
                    .externalSubscriptionId(externalId).status(status)
                    .currentPeriodStart(start).currentPeriodEnd(start.plus(14, ChronoUnit.DAYS))
                    .trialStart(hadTrial ? start : null).trialEnd(hadTrial ? start.plus(14, ChronoUnit.DAYS) : null)
                    .build());
        });
    }

    private int trialDaysSentForTrialPlanCheckout() {
        Mockito.clearInvocations(gateway);
        checkout.createSession(orgA, null, CheckoutSessionCreateDto.builder().planCode(TRIAL_PLAN).billingPeriod(BillingPeriod.MONTHLY).build());
        ArgumentCaptor<CreateSubscriptionCommand> command = ArgumentCaptor.forClass(CreateSubscriptionCommand.class);
        Mockito.verify(gateway).createSubscription(command.capture());
        return command.getValue().trialDays();
    }

    /** Razorpay's {@code subscription.authenticated}: mandate in place, nothing charged, first debit at {@code charge_at}. */
    private NormalizedBillingEvent authenticated(String eventId, Instant chargeAt) {
        return new NormalizedBillingEvent(ProviderId.RAZORPAY, eventId, NormalizedEventType.SUBSCRIPTION_AUTHENTICATED,
                Instant.now(), orgA, SUB, "cust_it", null, null,
                new GatewaySubscription(SUB, null, "cust_it", NormalizedSubscriptionStatus.AUTHENTICATED, null, null, chargeAt, null, null),
                null, null, null, null);
    }

    private void assertTrialUntil(Instant firstCharge) {
        Subscription row = projected();
        assertThat(row.getStatus()).isEqualTo(SubscriptionStatus.TRIALING);
        assertThat(row.getCurrentPeriodEnd()).isEqualTo(firstCharge);
        assertThat(row.getTrialEnd()).isEqualTo(firstCharge);
        assertThat(row.getTrialStart()).isNotNull();
    }

    @Test
    void theHistoryPageIsScopedToTheCallersOrganization() {
        inCommittedTx(() -> {
            events.save(event(orgA, "evt_a_1", "subscription.charged", "{\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_a\",\"amount\":499900,\"currency\":\"INR\"}}}}"));
            events.save(event(orgB, "evt_b_1", "subscription.charged", "{\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_b\",\"amount\":100,\"currency\":\"INR\"}}}}"));
            events.save(event(orgA, "evt_a_2", "payment.failed", "{}"));
        });

        List<BillingEventSummaryDto> page = checkout.listEvents(orgA);

        assertThat(page).extracting(BillingEventSummaryDto::getProviderEventId).containsExactlyInAnyOrder("evt_a_1", "evt_a_2");
        BillingEventSummaryDto charged = page.stream().filter(e -> "evt_a_1".equals(e.getProviderEventId())).findFirst().orElseThrow();
        assertThat(charged.getAmountPaise()).isEqualTo(499_900L);
        assertThat(charged.getReference()).isEqualTo("pay_a");
        assertThat(charged.getCurrency()).isEqualTo("INR");
        assertThat(checkout.listEvents(orgB)).extracting(BillingEventSummaryDto::getProviderEventId).containsExactly("evt_b_1");
    }

    private static BillingEvent event(Long org, String id, String type, String payload) {
        return BillingEvent.builder().provider(ProviderId.RAZORPAY).providerEventId(id).eventType(type).organizationId(org)
                .payload(payload).signatureVerified(true).status(BillingEventStatus.PROCESSED).receivedAt(Instant.now())
                .occurredAt(Instant.now()).build();
    }

    private static VerifyCheckoutDto verifyDto() {
        return VerifyCheckoutDto.builder().providerPaymentId("pay_it_1").providerSubscriptionId(SUB).providerSignature("stubbed").build();
    }

    private Subscription projected() {
        return inCommittedTx(() -> subscriptions.findByProviderAndExternalSubscriptionId(ProviderId.RAZORPAY, SUB).orElseThrow());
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
