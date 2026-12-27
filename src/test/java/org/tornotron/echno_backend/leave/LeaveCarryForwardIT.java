package org.tornotron.echno_backend.leave;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.tornotron.echno_backend.leave.LeaveCarryFixture.YEAR;
import static org.tornotron.echno_backend.leave.LeaveCarryFixture.clockOn;

/**
 * The carry-forward reconciliation (#1121) and the carry expiry (#1120) against a real
 * CockroachDB: the two new queries run as SQL, and a carry reconcile and an expiry are driven end
 * to end through {@link LeaveBalanceService#getOrCalculateBalance} with the reconciliation
 * switched on. The races are in {@link LeaveBalanceConcurrencyIT}.
 *
 * <p>Every figure is read back from the database. The fixture's policy carries at most five days
 * with a three-month expiry, so the carried credit is usable through 31 March and gone on 1 April.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionalWorkRunner.class, TransactionRetryTemplate.class, SimpleMeterRegistry.class})
class LeaveCarryForwardIT extends AbstractIntegrationTest {

    private static final LocalDate EXPIRY = LocalDate.of(YEAR, 4, 1);
    private static final List<LeaveStatus> APPROVED = List.of(LeaveStatus.APPROVED);
    private static final List<LeaveStatus> COMMITTED = List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING_APPROVAL);

    @Autowired private LeaveBalanceRepository balanceRepository;
    @Autowired private LeavePolicyRepository policyRepository;
    @Autowired private LeaveTransactionRepository transactionRepository;
    @Autowired private LeaveRequestRepository requestRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private TransactionRetryTemplate retryTemplate;
    @Autowired private PlatformTransactionManager txManager;

    @PersistenceContext
    private EntityManager entityManager;

    private LeaveCarryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new LeaveCarryFixture(entityManager, txManager).withEmployeeAndLastYear();
        TenantContext.setCurrentOrgId(fixture.organizationId);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private LeaveBalanceService service(LocalDate expiryEffectiveFrom, Clock clock) {
        LeaveCarryService carry = LeaveCarryFixture.carryService(
                balanceRepository, transactionRepository, requestRepository, expiryEffectiveFrom, clock);
        return LeaveCarryFixture.balanceService(balanceRepository, policyRepository, transactionRepository,
                employeeRepository, requestRepository, attendanceRepository, carry, retryTemplate, clock);
    }

    private void read(LeaveBalanceService service) {
        service.getOrCalculateBalance(fixture.employeeId, fixture.policyId, YEAR);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void theStartingBeforeQueryCountsWhatDrawsOnTheCarry() {
        long otherPolicy = new TransactionTemplate(txManager).execute(tx -> {
            LeavePolicy policy = new LeavePolicy();
            policy.setOrganization(entityManager.find(
                    org.tornotron.echno_backend.organization.Organization.class, fixture.organizationId));
            policy.setLeaveTypeCode("SL");
            policy.setLeaveTypeName("Sick Leave");
            policy.setAnnualQuota(6.0);
            policy.setCreatedAt(java.time.LocalDateTime.now());
            policy.setUpdatedAt(java.time.LocalDateTime.now());
            entityManager.persist(policy);
            entityManager.flush();
            return policy.getId();
        });

        fixture.request("Q-1", LocalDate.of(YEAR, 2, 2), LocalDate.of(YEAR, 2, 3), 2.0, LeaveStatus.APPROVED);
        // Starts before the expiry date and ends after it: counts in full.
        long straddling = fixture.request("Q-2", LocalDate.of(YEAR, 3, 30), LocalDate.of(YEAR, 4, 2), 4.0,
                LeaveStatus.APPROVED);
        // Starts on the expiry date: the carried credit is already gone, so it is not counted.
        fixture.request("Q-3", EXPIRY, EXPIRY, 1.0, LeaveStatus.APPROVED);
        fixture.request("Q-4", LocalDate.of(YEAR, 3, 10), LocalDate.of(YEAR, 3, 11), 1.5,
                LeaveStatus.PENDING_APPROVAL);
        fixture.request("Q-5", LocalDate.of(YEAR, 3, 12), LocalDate.of(YEAR, 3, 12), 1.0, LeaveStatus.CANCELLED);
        fixture.request(otherPolicy, "Q-6", LocalDate.of(YEAR, 2, 9), LocalDate.of(YEAR, 2, 9), 1.0,
                LeaveStatus.APPROVED);
        // Last year's December leave from the fixture is in another year and is not counted.

        Double approved = requestRepository.sumDaysStartingBefore(
                fixture.employeeId, fixture.policyId, YEAR, EXPIRY, APPROVED, null);
        Double committed = requestRepository.sumDaysStartingBefore(
                fixture.employeeId, fixture.policyId, YEAR, EXPIRY, COMMITTED, null);
        Double committedOtherThanTheEdit = requestRepository.sumDaysStartingBefore(
                fixture.employeeId, fixture.policyId, YEAR, EXPIRY, COMMITTED, straddling);
        Double nothingBooked = requestRepository.sumDaysStartingBefore(
                fixture.employeeId, fixture.policyId, YEAR, LocalDate.of(YEAR, 1, 15), COMMITTED, null);

        assertThat(approved).isEqualTo(6.0);
        assertThat(committed).isEqualTo(7.5);
        assertThat(committedOtherThanTheEdit).isEqualTo(3.5);
        assertThat(nothingBooked).isEqualTo(0.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void insertIfAbsentCreatesTheRowOnceWithZeroFigures() {
        int first = new TransactionTemplate(txManager).execute(tx -> balanceRepository.insertIfAbsent(
                fixture.employeeId, fixture.policyId, fixture.organizationId, YEAR));
        int second = new TransactionTemplate(txManager).execute(tx -> balanceRepository.insertIfAbsent(
                fixture.employeeId, fixture.policyId, fixture.organizationId, YEAR));

        assertThat(first).isEqualTo(1);
        assertThat(second).isZero();
        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(row.getOpeningBalance()).isEqualTo(0.0);
        assertThat(row.getCarryForwardFromPrevious()).isEqualTo(0.0);
        assertThat(row.getAccrued()).isEqualTo(0.0);
        assertThat(row.getLastCalculatedAt()).isNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void pendingDaysReservePriorCreditAndBackdatingCannotSpendItTwice() {
        fixture.thisYearAsSnapshot(5.0);
        fixture.request("OLD-HOLD", LocalDate.of(YEAR - 1, 11, 1), LocalDate.of(YEAR - 1, 11, 5),
                5.0, LeaveStatus.PENDING_APPROVAL);
        LeaveBalanceService service = service(LocalDate.of(YEAR, 1, 1), clockOn(2, 10));
        read(service);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(3.0);
        fixture.request("NEW-SPEND", LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 1, 5),
                5.0, LeaveStatus.APPROVED);
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            LeaveBalance next = service.lockSuccessors(fixture.employeeId, fixture.policyId, YEAR - 1).getFirst();
            next.setAccrued(2.0);
            next.setUsed(5.0);
            assertThat(next.getBookableBalance()).isZero();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.checkSuccessors(List.of(next), YEAR - 1, 1.0, LocalDate.of(YEAR - 1, 12, 31)))
                    .hasMessageContaining("following cycle");
            assertThat(next.getBookableBalance()).isZero();
        });
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aStaleSnapshotIsReconciledWithLastYearWithoutWritingLastYear() {
        // The old snapshot carried three days; last year rebuilt from its requests leaves eight
        // available, capped at five by the policy.
        long balanceId = fixture.thisYearAsSnapshot(3.0);
        LeaveBalance lastYearBefore = fixture.balanceRow(YEAR - 1);
        LeaveBalanceService service = service(LocalDate.of(YEAR, 1, 1), clockOn(2, 10));

        read(service);

        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(row.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(row.getOpeningBalance()).isEqualTo(5.0);
        assertThat(row.getCarryForwardExpiryDate()).isEqualTo(EXPIRY);
        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).containsExactly(2.0);
        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).isEmpty();

        LeaveBalance lastYearAfter = fixture.balanceRow(YEAR - 1);
        assertThat(lastYearAfter.getUpdatedAt()).isEqualTo(lastYearBefore.getUpdatedAt());
        assertThat(lastYearAfter.getUsed()).isEqualTo(0.0);
        assertThat(lastYearAfter.getLastCalculatedAt()).isEqualTo(lastYearBefore.getLastCalculatedAt());
        assertThat(fixture.transactionCount(fixture.previousBalanceId)).isZero();

        read(service);

        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).containsExactly(2.0);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(5.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aLateChangeToLastYearMovesTheCarryByAFurtherRow() {
        long balanceId = fixture.thisYearAsSnapshot(5.0);
        LeaveBalanceService service = service(LocalDate.of(YEAR, 1, 1), clockOn(2, 10));
        read(service);
        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).isEmpty();

        // A further four days approved late in last year leave four available there.
        fixture.request("LATE-1", LocalDate.of(YEAR - 1, 11, 3), LocalDate.of(YEAR - 1, 11, 6), 4.0,
                LeaveStatus.APPROVED);
        read(service);

        assertThat(fixture.ledger(balanceId, TransactionType.CARRY_FORWARD)).containsExactly(-1.0);
        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(row.getCarryForwardFromPrevious()).isEqualTo(4.0);
        assertThat(row.getOpeningBalance()).isEqualTo(4.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void readingNextCycleFirstReconcilesThisCycleBeforeUsingItsCarry() {
        // No expiry and a high limit, so every day this cycle carries reaches the next one.
        new TransactionTemplate(txManager).executeWithoutResult(tx -> entityManager
                .createQuery("UPDATE LeavePolicy p SET p.carryForwardExpiryMonths = null, "
                        + "p.carryForwardLimit = 30.0 WHERE p.id = :id")
                .setParameter("id", fixture.policyId)
                .executeUpdate());
        fixture.thisYearAsSnapshot(8.0);
        // Approved late in last year: last year now closes with four days, not eight.
        fixture.request("LATE-N", LocalDate.of(YEAR - 1, 11, 3), LocalDate.of(YEAR - 1, 11, 6), 4.0,
                LeaveStatus.APPROVED);

        // Next cycle is read before this one is, in December.
        service(LocalDate.of(YEAR, 1, 1), clockOn(12, 10))
                .getOrCalculateBalance(fixture.employeeId, fixture.policyId, YEAR + 1);

        LeaveBalance current = fixture.balanceRow(YEAR);
        assertThat(current.getCarryForwardFromPrevious()).isEqualTo(4.0);
        assertThat(current.getOpeningBalance()).isEqualTo(4.0);
        assertThat(fixture.balanceRow(YEAR + 1).getCarryForwardFromPrevious()).isEqualTo(LeaveDays.round(
                4.0 + current.getAccrued() - current.getUsed() - current.getPending()));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void unusedCarryExpiresAndIsRestoredWhenItsUseChanges() {
        long balanceId = fixture.thisYearAsSnapshot(5.0);
        long february = fixture.request("E-1", LocalDate.of(YEAR, 2, 2), LocalDate.of(YEAR, 2, 3), 2.0,
                LeaveStatus.APPROVED);
        // Leave after the expiry date draws on accrual and does not shield any carry.
        fixture.request("E-2", LocalDate.of(YEAR, 5, 4), LocalDate.of(YEAR, 5, 4), 1.0, LeaveStatus.APPROVED);

        LeaveBalanceService beforeExpiry = service(LocalDate.of(YEAR, 1, 1), clockOn(3, 31));
        read(beforeExpiry);
        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).isEmpty();

        LeaveBalanceService afterExpiry = service(LocalDate.of(YEAR, 1, 1), clockOn(4, 10));
        read(afterExpiry);

        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).containsExactly(-3.0);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(2.0);
        assertThat(fixture.balanceRow(YEAR).getCarryForwardFromPrevious()).isEqualTo(5.0);

        read(afterExpiry);
        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).containsExactly(-3.0);

        // Cancelling the February leave leaves all five carried days unused.
        fixture.setStatus(february, LeaveStatus.CANCELLED);
        read(afterExpiry);

        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).containsExactly(-3.0, -2.0);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(0.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anOpeningBalanceThatDriftedFromTheLedgerIsRebuiltNotAdjusted() {
        long balanceId = fixture.thisYearAsSnapshot(5.0);
        LeaveBalanceService service = service(LocalDate.of(YEAR, 1, 1), clockOn(4, 10));
        read(service);
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(0.0);
        long rows = fixture.transactionCount(balanceId);

        new TransactionTemplate(txManager).executeWithoutResult(tx -> entityManager
                .createQuery("UPDATE LeaveBalance lb SET lb.openingBalance = 42.0 WHERE lb.id = :id")
                .setParameter("id", balanceId)
                .executeUpdate());
        read(service);

        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(0.0);
        assertThat(fixture.transactionCount(balanceId)).isEqualTo(rows);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anExpiryBeforeTheCutOffIsGrandfathered() {
        long balanceId = fixture.thisYearAsSnapshot(5.0);
        LeaveBalanceService service = service(LocalDate.of(YEAR, 5, 1), clockOn(6, 1));

        read(service);

        assertThat(fixture.ledger(balanceId, TransactionType.EXPIRY)).isEmpty();
        assertThat(fixture.balanceRow(YEAR).getOpeningBalance()).isEqualTo(5.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aBalanceOpenedOnTheReadPathPostsItsCarryAsALedgerRow() {
        LeaveBalanceService service = service(LocalDate.of(YEAR, 1, 1), clockOn(2, 10));

        read(service);

        LeaveBalance row = fixture.balanceRow(YEAR);
        assertThat(row.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(row.getOpeningBalance()).isEqualTo(5.0);
        assertThat(fixture.ledger(row.getId(), TransactionType.CARRY_FORWARD)).containsExactly(5.0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void usageQueriesAgreeOnTheDecemberBoundary() {
        long policyId = new TransactionTemplate(txManager).execute(tx -> {
            LeavePolicy policy = new LeavePolicy();
            policy.setOrganization(entityManager.find(
                    org.tornotron.echno_backend.organization.Organization.class, fixture.organizationId));
            policy.setLeaveTypeCode("CL");
            policy.setLeaveTypeName("Casual Leave");
            policy.setLeaveYearStartMonth(12);
            policy.setAnnualQuota(12.0);
            policy.setCarryForwardLimit(0.0);
            entityManager.persist(policy);
            entityManager.flush();
            return policy.getId();
        });
        LocalDate start = LocalDate.of(YEAR, 12, 1);
        fixture.request(policyId, "OLD", start.minusDays(1), start.minusDays(1), 1.0, LeaveStatus.APPROVED);
        fixture.request(policyId, "NEW", start, start.plusDays(1), 2.0, LeaveStatus.APPROVED);
        fixture.request(policyId, "HOLD", start.plusMonths(1), start.plusMonths(1), 1.0, LeaveStatus.PENDING_APPROVAL);
        Long employee = fixture.employeeId;
        assertThat(requestRepository.sumApprovedDaysByEmployeePolicyYear(employee, policyId, YEAR)).isEqualTo(1.0);
        assertThat(requestRepository.sumApprovedDaysByEmployeePolicyYear(employee, policyId, YEAR + 1)).isEqualTo(2.0);
        assertThat(requestRepository.sumPendingDaysByEmployeePolicyYear(employee, policyId, YEAR + 1)).isEqualTo(1.0);
        assertThat(requestRepository.sumDaysStartingBefore(employee, policyId, YEAR + 1,
                start.plusMonths(2), COMMITTED, null)).isEqualTo(3.0);
    }
}
