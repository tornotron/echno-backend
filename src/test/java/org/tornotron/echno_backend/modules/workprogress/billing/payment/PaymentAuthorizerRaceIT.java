package org.tornotron.echno_backend.modules.workprogress.billing.payment;

import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.mapper.ShiftTimingMapperImpl;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.employee.mapper.EmployeeMapperImpl;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.matrix.service.MatrixRoleHolders;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillStatus;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBill;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizerChangedException;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizers;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.ProjectPaymentAuthorizer;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.ProjectPaymentAuthorizerRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.RaiseBillPaymentRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.BillPaymentGateways;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingAccess;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingSupport;
import org.tornotron.echno_backend.modules.workprogress.billing.service.ContractBillService;
import org.tornotron.echno_backend.modules.workprogress.billing.service.ContractBillingRecords;
import org.tornotron.echno_backend.modules.workprogress.billing.service.ContractBillingService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.payable.Payable;
import org.tornotron.echno_backend.payable.PayableAccessStubs;
import org.tornotron.echno_backend.payable.PayableService;
import org.tornotron.echno_backend.payable.mapper.PayableMapperImpl;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.subcontract.mapper.SubContractMapperImpl;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.wbs.ScheduleIntegrationSupport;
import org.tornotron.echno_backend.wbs.WbsElementService;
import org.tornotron.echno_backend.wbs.mapper.WbsElementMapperImpl;

/**
 * Replacing a project's payment authorizer while a payment is being authorized, on real threads against
 * the real CockroachDB (#1211). Everything the threads touch is committed, so each runs in its own
 * transaction as a request would; the test's own transaction stays idle and is never used for them.
 *
 * <p>The invariant: no signature is ever stored for someone who was not the project's authorizer when it
 * committed. Either the signature commits first and the change after it, or the signature is refused
 * (409 when it began under the outgoing authorizer, 403 when it began after the change).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// The same configuration as BillPaymentServiceIT, so the two share one cached context.
@Import({ClientRemarkGate.class, BillPaymentService.class, BillPaymentStore.class, PaymentAuthorizers.class, ContractBillService.class, ContractBillingService.class, BillingAccess.class,
        BillingSupport.class, ContractBillingRecords.class, PayableService.class, PayableMapperImpl.class,
        SubContractMapperImpl.class, WbsElementService.class, WbsElementMapperImpl.class, EmployeeMapperImpl.class, MatrixRoleHolders.class,
        ShiftTimingMapperImpl.class, TenantEntityHelper.class, ScheduleIntegrationSupport.FixedClocks.class,
        PayableAccessStubs.AllowingEverything.class, TransactionRetryTemplate.class, TransactionalWorkRunner.class,
        BillPaymentServiceIT.Metrics.class, org.tornotron.echno_backend.support.StaffReaderView.class})
class PaymentAuthorizerRaceIT extends ScheduleIntegrationSupport {

    private static final int ROUNDS = 6;

    @Autowired
    private BillPaymentService payments;

    @Autowired
    private BillPaymentStore store;

    @Autowired
    private PaymentAuthorizers authorizers;

    @Autowired
    private ProjectPaymentAuthorizerRepository authorizerRows;

    @Autowired
    private TransactionRetryTemplate retry;

    @Autowired
    private PlatformTransactionManager txManager;

    @MockitoBean
    private UserContextService userContext;

    @MockitoBean(name = "orgSecurity")
    private OrganizationSecurityService orgSecurity;

    @MockitoBean
    private CallerAccess callerAccess;

    @MockitoBean
    private BillPaymentGateways gateways;

    private Long requesterUserId;
    private Long meeraEmployeeId;
    private Long meeraUserId;
    private Long arunEmployeeId;
    private final List<Long> createdEmployees = new ArrayList<>();
    private final List<Long> createdUsers = new ArrayList<>();

    @BeforeEach
    void committedActors() {
        when(gateways.forOrganization(any())).thenReturn(Optional.empty());
        when(gateways.providerFor(any())).thenReturn(BillPaymentProvider.MANUAL);
        committed(() -> {
            requesterUserId = (Long) entityManager.createQuery("SELECT e.user.id FROM Employee e WHERE e.id = :id")
                    .setParameter("id", employeeAId).getSingleResult();
            meeraEmployeeId = employee("Meera Finance");
            meeraUserId = createdUsers.getLast();
            arunEmployeeId = employee("Arun Finance");
            authorizers.set(projectAId, meeraEmployeeId, requesterUserId);
            return null;
        });
        // Every signature in this test is Meera's; her role holds no authority, so only the naming counts.
        when(userContext.getCurrentUserId()).thenReturn(meeraUserId);
    }

    @AfterEach
    void removeWhatTheThreadsCommitted() {
        committed(() -> {
            for (String table : List.of("contract_bill_payment", "project_payment_authorizer_change",
                    "project_payment_authorizer")) {
                entityManager.createNativeQuery("DELETE FROM " + table + " WHERE organization_id = :org")
                        .setParameter("org", orgAId).executeUpdate();
            }
            if (!createdEmployees.isEmpty()) {
                entityManager.createNativeQuery("DELETE FROM employee WHERE id IN (:ids)")
                        .setParameter("ids", createdEmployees).executeUpdate();
                entityManager.createNativeQuery("DELETE FROM users_table WHERE id IN (:ids)")
                        .setParameter("ids", createdUsers).executeUpdate();
            }
            return null;
        });
    }

    /**
     * The change holds the authorizer row's lock when the signature reaches it, so the signature waits;
     * the change then commits, and the signature, begun under Meera, is refused with nothing stored.
     */
    @Test
    void aSignatureWaitingOnAChangeOfAuthorizerIsRefusedOnceTheChangeCommits() throws Exception {
        UUID paymentId = requestedPayment(1);
        PaymentAuthorizers.Stamp startedUnder = tenant(() -> store.authorizerStamp(paymentId));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch locked = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Future<?> change = pool.submit(() -> committedInTenant(() -> {
                ProjectPaymentAuthorizer row = authorizerRows.lockForProject(orgAId, projectAId).orElseThrow();
                locked.countDown();
                awaitQuietly(release);
                row.setEmployeeId(arunEmployeeId);
                authorizerRows.save(row);
                return null;
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            Future<Throwable> signature = pool.submit(outcomeOf(() -> tenant(() -> {
                retry.executeWithoutResult("PaymentAuthorizerRaceIT.authorize",
                        () -> store.authorize(paymentId, meeraUserId, startedUnder));
                return null;
            })));
            awaitAWaiterOnTheAuthorizerRow();
            release.countDown();

            change.get(60, TimeUnit.SECONDS);
            assertThat(signature.get(60, TimeUnit.SECONDS))
                    .isInstanceOf(PaymentAuthorizerChangedException.class)
                    .hasMessageContaining("now Arun Finance");
        } finally {
            pool.shutdownNow();
        }
        PaymentRow row = paymentRow(paymentId);
        assertThat(row.status()).isEqualTo(BillPaymentStatus.REQUESTED.name());
        assertThat(row.authorizedBy()).isNull();
    }

    /**
     * Replacing the authorizer and authorizing, started together, round after round through the service
     * as a request calls it. Whatever the interleaving, a stored signature is Meera's and committed before
     * the change that replaced her; otherwise the signature was refused and nothing was stored.
     */
    @Test
    void replacingTheAuthorizerAndAuthorizingAtOnceNeverStoresASignatureForANonAuthorizer() throws Exception {
        List<UUID> paymentIds = new ArrayList<>();
        for (int round = 1; round <= ROUNDS; round++) {
            paymentIds.add(requestedPayment(round));
        }
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (UUID paymentId : paymentIds) {
                committedInTenant(() -> authorizers.set(projectAId, meeraEmployeeId, requesterUserId));
                CyclicBarrier start = new CyclicBarrier(2);
                Future<?> change = pool.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    return tenant(() -> authorizers.set(projectAId, arunEmployeeId, requesterUserId));
                });
                Future<Throwable> signature = pool.submit(outcomeOf(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    return tenant(() -> payments.authorize(paymentId));
                }));
                change.get(60, TimeUnit.SECONDS);
                Throwable outcome = signature.get(60, TimeUnit.SECONDS);

                PaymentRow row = paymentRow(paymentId);
                if (outcome == null) {
                    assertThat(row.status()).isEqualTo(BillPaymentStatus.AUTHORIZED.name());
                    assertThat(row.authorizedBy()).isEqualTo(meeraUserId);
                    assertThat(row.authorizedAs()).isEqualTo(BillPaymentAuthority.PROJECT_AUTHORIZER.name());
                    assertThat(row.committedAt())
                            .as("the signature committed while Meera was still the authorizer")
                            .isLessThan(latestChangeToArunCommittedAt());
                } else {
                    assertThat(outcome).isInstanceOfAny(PaymentAuthorizerChangedException.class,
                            AccessDeniedException.class);
                    assertThat(row.status()).isEqualTo(BillPaymentStatus.REQUESTED.name());
                    assertThat(row.authorizedBy()).isNull();
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- helpers

    private record PaymentRow(String status, Long authorizedBy, String authorizedAs, BigDecimal committedAt) {}

    private PaymentRow paymentRow(UUID paymentId) {
        return committed(() -> {
            Object[] r = (Object[]) entityManager.createNativeQuery("SELECT status, authorized_by, authorized_as, "
                            + "crdb_internal_mvcc_timestamp FROM contract_bill_payment WHERE id = :id")
                    .setParameter("id", paymentId).getSingleResult();
            return new PaymentRow((String) r[0], r[1] == null ? null : ((Number) r[1]).longValue(), (String) r[2],
                    new BigDecimal(r[3].toString()));
        });
    }

    private BigDecimal latestChangeToArunCommittedAt() {
        return committed(() -> new BigDecimal(entityManager.createNativeQuery("SELECT max(crdb_internal_mvcc_timestamp) "
                        + "FROM project_payment_authorizer_change WHERE organization_id = :org AND employee_id = :arun")
                .setParameter("org", orgAId).setParameter("arun", arunEmployeeId).getSingleResult().toString()));
    }

    /**
     * Waits for a transaction to be queued on the authorizer row's lock, so the change is released only
     * once the signature is caught mid-flight, and fails if none is seen. CockroachDB lists a waiter in
     * {@code crdb_internal.cluster_locks} as not granted.
     */
    private void awaitAWaiterOnTheAuthorizerRow() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Number waiting = committed(() -> (Number) entityManager.createNativeQuery("SELECT count(*) FROM "
                    + "crdb_internal.cluster_locks WHERE table_name = 'project_payment_authorizer' AND NOT granted")
                    .getSingleResult());
            if (waiting.longValue() > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("the signature never queued on the authorizer row's lock");
    }

    /** An approved bill with its payable and one payment raised on it, all committed. */
    private UUID requestedPayment(int round) {
        return committedInTenant(() -> {
            Organization org = entityManager.find(Organization.class, orgAId);
            Payable payable = new Payable();
            payable.setPayableNumber("PAY-RACE-" + UUID.randomUUID().toString().substring(0, 8));
            payable.setContractorName("Sree Builders");
            payable.setProject(entityManager.find(Project.class, projectAId));
            payable.setOrganization(org);
            payable.setAmountRecorded(new BigDecimal("1000.00"));
            payable.setAmountPaid(BigDecimal.ZERO);
            entityManager.persist(payable);

            ContractBill bill = new ContractBill();
            bill.setOrganization(org);
            bill.setProjectId(projectAId);
            bill.setSubContractId(subContractAId);
            bill.setBillingModel(BillingModel.RUNNING_ACCOUNT);
            bill.setBillNumber("RA-RACE-" + round);
            bill.setSequenceNo(round);
            bill.setStatus(BillStatus.APPROVED);
            bill.setNetPayable(new BigDecimal("1000.00"));
            bill.setPayableId(payable.getId());
            entityManager.persist(bill);
            entityManager.flush();

            store.raise(bill.getId(), new RaiseBillPaymentRequest(new BigDecimal("100.00"), null), requesterUserId);
            entityManager.flush();
            return (UUID) entityManager.createNativeQuery("SELECT id FROM contract_bill_payment WHERE bill_id = :bill")
                    .setParameter("bill", bill.getId()).getSingleResult();
        });
    }

    private Long employee(String name) {
        User user = new User();
        user.setName(name);
        entityManager.persist(user);
        Employee employee = new Employee();
        employee.setOrganization(entityManager.find(Organization.class, orgAId));
        employee.setUser(user);
        employee.setEmployeeName(name);
        employee.setEmployeeId("RACE-" + UUID.randomUUID().toString().substring(0, 8));
        employee.setGender("U");
        employee.setPhoneNumber("0000000000");
        employee.setEmailAddress(UUID.randomUUID().toString().substring(0, 12) + "@emp.test");
        employee.setDateOfBirth(java.time.LocalDateTime.of(1990, 1, 1, 0, 0));
        employee.setStatus(EmployeeStatus.active);
        employee.setOrgRoles(new HashSet<>());
        entityManager.persist(employee);
        entityManager.flush();
        createdUsers.add(user.getId());
        createdEmployees.add(employee.getId());
        return employee.getId();
    }

    /** Runs in a transaction of its own that commits, whatever the calling thread already has open. */
    private <T> T committed(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }

    private <T> T committedInTenant(Supplier<T> work) {
        return tenant(() -> committed(work));
    }

    /** Runs with organization A as the tenant on this thread, which a worker thread does not inherit. */
    private <T> T tenant(Supplier<T> work) {
        Long previous = TenantContext.getCurrentOrgId();
        TenantContext.setCurrentOrgId(orgAId);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrentOrgId(previous);
            }
        }
    }

    /** What the work threw, or null when it returned; a worker's failure is the outcome under test. */
    private static Callable<Throwable> outcomeOf(Callable<?> work) {
        return () -> {
            try {
                work.call();
                return null;
            } catch (RuntimeException | AssertionError e) {
                return e;
            }
        };
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never released the change");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
