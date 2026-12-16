package org.tornotron.echno_backend.leave;

import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import java.time.Clock;
import java.time.LocalDate;
import static org.tornotron.echno_backend.leave.LeaveCarryFixture.YEAR;
import static org.tornotron.echno_backend.leave.LeaveCarryFixture.clockOn;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.User;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Concurrency test for the leave-balance mutation lock against a real CockroachDB.
 * Several threads adjust the same balance at once; without the pessimistic write
 * lock that {@code adjustBalance} now takes, they read the same accrued value and
 * write over each other, erasing adjustments. With the lock they serialize.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionalWorkRunner.class, TransactionRetryTemplate.class, SimpleMeterRegistry.class})
class LeaveBalanceConcurrencyIT extends AbstractIntegrationTest {

    @Autowired
    private LeaveBalanceRepository balanceRepository;

    @Autowired
    private PlatformTransactionManager txManager;

    @Autowired private LeavePolicyRepository policyRepository;
    @Autowired private LeaveTransactionRepository transactionRepository;
    @Autowired private LeaveRequestRepository requestRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private TransactionRetryTemplate retryTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentAdjustments_doNotLoseUpdates() throws Exception {
        int year = 2026;
        long[] ids = seed(year);
        long employeeId = ids[0];
        long policyId = ids[1];
        int threads = 4;
        double increment = 5.0;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                startGate.await();
                new TransactionTemplate(txManager).executeWithoutResult(status -> {
                    LeaveBalance balance = balanceRepository
                            .lockByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year)
                            .orElseThrow();
                    balance.setAccrued(balance.getAccrued() + increment);
                    balanceRepository.save(balance);
                });
                return null;
            }));
        }
        startGate.countDown();
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        LeaveBalance finalBalance = balanceRepository
                .findByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year)
                .orElseThrow();
        assertThat(finalBalance.getAccrued()).isEqualTo(threads * increment);
    }

    /** Runs every task at once behind a start gate and waits for all of them, rethrowing a failure. */
    private static void race(List<Callable<Void>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> task : tasks) {
            futures.add(pool.submit(() -> {
                startGate.await();
                return task.call();
            }));
        }
        startGate.countDown();
        try {
            for (Future<Void> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private long[] seed(int year) {
        return new TransactionTemplate(txManager).execute(status -> {
            Organization org = new Organization();
            org.setOrganizationName("Leave Org");
            org.setOrganizationAddress("addr");
            org.setOrganizationEmail("leave-" + year + "@example.test");
            org.setOrganizationPhone("0000000000");
            entityManager.persist(org);

            User user = new User();
            user.setName("leave-user");
            entityManager.persist(user);

            Employee employee = new Employee();
            employee.setOrganization(org);
            employee.setUser(user);
            employee.setEmployeeName("leave-user");
            employee.setGender("U");
            employee.setPhoneNumber("0000000000");
            employee.setEmailAddress("leave-" + year + "@emp.test");
            employee.setJoiningDate(LocalDateTime.of(year, 1, 1, 0, 0));
            employee.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
            entityManager.persist(employee);

            LeavePolicy policy = new LeavePolicy();
            policy.setOrganization(org);
            policy.setLeaveTypeCode("AL");
            policy.setLeaveTypeName("Annual Leave");
            policy.setAnnualQuota(20.0);
            policy.setCreatedAt(LocalDateTime.now());
            policy.setUpdatedAt(LocalDateTime.now());
            entityManager.persist(policy);

            LeaveBalance balance = new LeaveBalance();
            balance.setOrganization(org);
            balance.setEmployee(employee);
            balance.setLeavePolicy(policy);
            balance.setYear(year);
            balance.setAccrued(0.0);
            balance.setCreatedAt(LocalDateTime.now());
            entityManager.persist(balance);

            entityManager.flush();
            return new long[] {employee.getId(), policy.getId(), org.getId()};
        });

    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentJanuaryReadsCreateOneBalanceAndCloseDecemberOnce() throws Exception {
        int year = 2025;
        long[] ids = seed(year - 1);
        java.time.Clock clock = java.time.Clock.fixed(java.time.Instant.parse("2025-01-02T12:00:00Z"),
                java.time.ZoneOffset.UTC);
        LeaveBalanceService service = new LeaveBalanceService(balanceRepository, policyRepository,
                transactionRepository, employeeRepository, mock(LeaveTransactionMapper.class),
                mock(LeaveBalanceMapper.class), new LeaveAccrualService(balanceRepository, transactionRepository,
                requestRepository, attendanceRepository, clock), LeaveCarryService.disabled(), retryTemplate);
        Callable<Void> read = () -> {
            TenantContext.setCurrentOrgId(ids[2]);
            try {
                service.getOrCalculateBalance(ids[0], ids[1], year);
            } finally {
                TenantContext.clear();
            }
            return null;
        };
        race(List.of(read, read));
        LeaveBalance opened = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(ids[0], ids[1], year)
                .orElseThrow();
        assertThat(opened.getOpeningBalance()).isEqualTo(20.0);
        LeaveBalance previous = balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(ids[0], ids[1], year - 1)
                .orElseThrow();
        assertThat(transactionRepository.findByBalanceAndTypeAndMonthYear(previous.getId(),
                org.tornotron.echno_backend.leave.enums.TransactionType.ACCRUAL, 12, year - 1)).hasSize(1);
    }
    private LeaveBalanceService carryEnabledService(Clock clock) {
        LeaveCarryService carry = LeaveCarryFixture.carryService(
                balanceRepository, transactionRepository, requestRepository, LocalDate.of(YEAR, 1, 1), clock);
        return LeaveCarryFixture.balanceService(balanceRepository, policyRepository, transactionRepository,
                employeeRepository, requestRepository, attendanceRepository, carry, retryTemplate, clock);
    }

    private Callable<Void> readAs(LeaveBalanceService service, LeaveCarryFixture fixture) {
        return () -> {
            TenantContext.setCurrentOrgId(fixture.organizationId);
            try {
                service.getOrCalculateBalance(fixture.employeeId, fixture.policyId, YEAR);
            } finally {
                TenantContext.clear();
            }
            return null;
        };
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoConcurrentFirstReads_openTheRowAndPostTheCarryOnce() throws Exception {
        // No row for this year yet: both reads have to create it, as on 1 January.
        LeaveCarryFixture fixture = new LeaveCarryFixture(entityManager, txManager).withEmployeeAndLastYear();
        LeaveBalanceService service = carryEnabledService(clockOn(2, 10));

        race(List.of(readAs(service, fixture), readAs(service, fixture)));

        assertThat(fixture.balanceRowCount(YEAR)).isEqualTo(1);
        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(fixture.ledger(row.getId(), TransactionType.CARRY_FORWARD)).containsExactly(5.0);
        assertThat(row.getOpeningBalance()).isEqualTo(5.0);
        // The accrual check runs under the same lock, so no month is posted twice either.
        List<Integer> months = fixture.accrualMonths(row.getId());
        assertThat(months).doesNotHaveDuplicates();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentFirstReadsAfterTheExpiry_postTheCarryAndTheExpiryOnce() throws Exception {
        // The row exists as the old snapshot left it (three days carried where five are due), and
        // the expiry date has passed: the first read posts both rows, the others find nothing.
        LeaveCarryFixture fixture = new LeaveCarryFixture(entityManager, txManager).withEmployeeAndLastYear();
        long balanceId = fixture.thisYearAsSnapshot(3.0);
        LeaveBalanceService service = carryEnabledService(clockOn(4, 10));

        List<Callable<Void>> reads = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            reads.add(readAs(service, fixture));
        }
        race(reads);

        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).containsExactly(2.0);
        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).containsExactly(-5.0);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(0.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anApprovalRacingAReadSerializesOnTheBalanceLock() throws Exception {
        LeaveCarryFixture fixture = new LeaveCarryFixture(entityManager, txManager).withEmployeeAndLastYear();
        long balanceId = fixture.thisYearAsSnapshot(3.0);
        long requestId = fixture.request("RACE-1", LocalDate.of(YEAR, 2, 2), LocalDate.of(YEAR, 2, 3), 2.0,
                LeaveStatus.PENDING_APPROVAL);
        new TransactionTemplate(txManager).executeWithoutResult(tx ->
                entityManager.find(LeaveBalance.class, balanceId).setPending(2.0));
        LeaveBalanceService service = carryEnabledService(clockOn(4, 10));

        Callable<Void> approval = () -> {
            new TransactionTemplate(txManager).executeWithoutResult(tx -> {
                LeaveRequest request = requestRepository
                        .lockByIdAndOrganizationId(requestId, fixture.organizationId)
                        .orElseThrow();
                LeaveBalance balance = balanceRepository
                        .lockByEmployeeIdAndLeavePolicyIdAndYear(fixture.employeeId, fixture.policyId, YEAR)
                        .orElseThrow();
                request.setStatus(LeaveStatus.APPROVED);
                requestRepository.save(request);
                balance.setPending(Math.max(0.0, balance.getPending() - 2.0));
                balance.setUsed(balance.getUsed() + 2.0);
                balanceRepository.save(balance);
            });
            return null;
        };

        race(List.of(readAs(service, fixture), approval));
        // Whichever ran first, the next read settles the expiry against the approved leave.
        readAs(service, fixture).call();

        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(row.getUsed()).isEqualTo(2.0);
        assertThat(row.getPending()).isEqualTo(0.0);
        assertThat(row.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).containsExactly(2.0);
        // Five carried, two drawn before the expiry date: three expired, in one row or two.
        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY).stream().mapToDouble(Double::doubleValue).sum())
                .isEqualTo(-3.0);
        assertThat(row.getOpeningBalance()).isEqualTo(2.0);
    }
}
