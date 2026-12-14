package org.tornotron.echno_backend.leave;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.user.User;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;

/**
 * Rows and services for the carry-forward integration tests, written against a real CockroachDB.
 *
 * <p>The balance service is wired from the real repositories, the real accrual service and the
 * real retry template, with a {@link LeaveCarryService} switched on and pinned to a given date.
 * Only the two DTO mappers are mocks: the tests read the figures back from the database, never
 * from the DTO.
 *
 * <p>The year under test is the real current year, because the accrual service (left as it is by
 * this change) reads the system clock to decide whether a balance needs recalculating. Balances
 * the tests create already carry this month's calculation stamp, so the accrual service leaves
 * them alone and the figures asserted are the carry service's alone.
 */
final class LeaveCarryFixture {

    static final int YEAR = LocalDate.now().getYear();

    private final EntityManager entityManager;
    private final PlatformTransactionManager txManager;

    long organizationId;
    long employeeId;
    long policyId;
    long previousBalanceId;
    private String tag;

    LeaveCarryFixture(EntityManager entityManager, PlatformTransactionManager txManager) {
        this.entityManager = entityManager;
        this.txManager = txManager;
    }

    static Clock clockOn(int month, int day) {
        return Clock.fixed(LocalDate.of(YEAR, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault());
    }

    static LeaveCarryService carryService(LeaveBalanceRepository balances, LeaveTransactionRepository transactions,
                                          LeaveRequestRepository requests, LocalDate expiryEffectiveFrom, Clock clock) {
        return new LeaveCarryService(balances, transactions, requests, true, expiryEffectiveFrom, clock);
    }

    static LeaveBalanceService balanceService(
            LeaveBalanceRepository balances, LeavePolicyRepository policies, LeaveTransactionRepository transactions,
            EmployeeRepository employees, LeaveRequestRepository requests, AttendanceRepository attendance,
            LeaveCarryService carry, TransactionRetryTemplate retryTemplate, TransactionalWorkRunner runner) {
        return new LeaveBalanceService(balances, policies, transactions, employees,
                mock(LeaveTransactionMapper.class), mock(LeaveBalanceMapper.class),
                new LeaveAccrualService(balances, transactions, requests, attendance),
                carry, retryTemplate, runner);
    }

    /**
     * An employee who joined three years ago, an annual policy carrying at most five days with a
     * three-month expiry (so carried credit is gone on 1 April of {@link #YEAR}), and last year's
     * balance: ten days accrued and a two-day approved leave in December. Rebuilt, last year ends
     * with eight days available, so five are carried into this year.
     */
    LeaveCarryFixture withEmployeeAndLastYear() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            Organization org = new Organization();
            org.setOrganizationName("Carry Org " + tag);
            org.setOrganizationAddress("addr");
            org.setOrganizationEmail("carry-" + tag + "@example.test");
            org.setOrganizationPhone("0000000000");
            entityManager.persist(org);

            User user = new User();
            user.setKeycloakId("kc-carry-" + tag);
            user.setName("carry-" + tag);
            entityManager.persist(user);

            Employee employee = new Employee();
            employee.setOrganization(org);
            employee.setUser(user);
            employee.setEmployeeName("carry-" + tag);
            employee.setGender("U");
            employee.setPhoneNumber("0000000000");
            employee.setEmailAddress("carry-" + tag + "@emp.test");
            employee.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
            employee.setJoiningDate(LocalDateTime.of(YEAR - 3, 1, 10, 9, 0));
            entityManager.persist(employee);

            LeavePolicy policy = new LeavePolicy();
            policy.setOrganization(org);
            policy.setLeaveTypeCode("AL");
            policy.setLeaveTypeName("Annual Leave");
            policy.setAnnualQuota(12.0);
            policy.setCarryForwardLimit(5.0);
            policy.setCarryForwardExpiryMonths(3);
            policy.setCreatedAt(LocalDateTime.now());
            policy.setUpdatedAt(LocalDateTime.now());
            entityManager.persist(policy);

            LeaveBalance previous = balance(org, employee, policy, YEAR - 1, 0.0);
            previous.setAccrued(10.0);
            // Stale on purpose: the row never saw the December approval below. The carry must
            // rebuild last year's figure from its requests rather than trust this column.
            previous.setUsed(0.0);
            entityManager.persist(previous);

            entityManager.persist(request(org, employee, policy, "LR-" + tag + "-P",
                    LocalDate.of(YEAR - 1, 12, 22), LocalDate.of(YEAR - 1, 12, 23), 2.0, LeaveStatus.APPROVED));

            entityManager.flush();
            organizationId = org.getId();
            employeeId = employee.getId();
            policyId = policy.getId();
            previousBalanceId = previous.getId();
        });
        return this;
    }

    /** This year's row as the old snapshot left it: {@code carried} days carried, opening equal to it. */
    long thisYearAsSnapshot(double carried) {
        return new TransactionTemplate(txManager).execute(status -> {
            LeaveBalance balance = balance(
                    entityManager.find(Organization.class, organizationId),
                    entityManager.find(Employee.class, employeeId),
                    entityManager.find(LeavePolicy.class, policyId), YEAR, carried);
            entityManager.persist(balance);
            entityManager.flush();
            return balance.getId();
        });
    }

    long request(String number, LocalDate start, LocalDate end, double days, LeaveStatus status) {
        return request(policyId, number, start, end, days, status);
    }

    long request(long forPolicyId, String number, LocalDate start, LocalDate end, double days, LeaveStatus status) {
        return new TransactionTemplate(txManager).execute(tx -> {
            LeaveRequest request = request(
                    entityManager.find(Organization.class, organizationId),
                    entityManager.find(Employee.class, employeeId),
                    entityManager.find(LeavePolicy.class, forPolicyId), tag + "-" + number, start, end, days, status);
            entityManager.persist(request);
            entityManager.flush();
            return request.getId();
        });
    }

    void setStatus(long requestId, LeaveStatus status) {
        new TransactionTemplate(txManager).executeWithoutResult(tx ->
                entityManager.find(LeaveRequest.class, requestId).setStatus(status));
    }

    LeaveBalance balanceRow(int year) {
        return new TransactionTemplate(txManager).execute(tx -> entityManager.createQuery(
                        "SELECT lb FROM LeaveBalance lb WHERE lb.employee.id = :e AND lb.leavePolicy.id = :p "
                                + "AND lb.year = :y", LeaveBalance.class)
                .setParameter("e", employeeId).setParameter("p", policyId).setParameter("y", year)
                .getSingleResult());
    }

    long balanceRowCount(int year) {
        return new TransactionTemplate(txManager).execute(tx -> entityManager.createQuery(
                        "SELECT COUNT(lb) FROM LeaveBalance lb WHERE lb.employee.id = :e AND lb.leavePolicy.id = :p "
                                + "AND lb.year = :y", Long.class)
                .setParameter("e", employeeId).setParameter("p", policyId).setParameter("y", year)
                .getSingleResult());
    }

    List<Double> ledger(long balanceId, TransactionType type) {
        return new TransactionTemplate(txManager).execute(tx -> entityManager.createQuery(
                        "SELECT lt.days FROM LeaveTransaction lt WHERE lt.leaveBalance.id = :b "
                                + "AND lt.transactionType = :t ORDER BY lt.id", Double.class)
                .setParameter("b", balanceId).setParameter("t", type)
                .getResultList());
    }

    List<Integer> accrualMonths(long balanceId) {
        return new TransactionTemplate(txManager).execute(tx -> entityManager.createQuery(
                        "SELECT lt.referenceMonth FROM LeaveTransaction lt WHERE lt.leaveBalance.id = :b "
                                + "AND lt.transactionType = :t ORDER BY lt.referenceMonth", Integer.class)
                .setParameter("b", balanceId).setParameter("t", TransactionType.ACCRUAL)
                .getResultList());
    }

    long transactionCount(long balanceId) {
        return new TransactionTemplate(txManager).execute(tx -> entityManager.createQuery(
                        "SELECT COUNT(lt) FROM LeaveTransaction lt WHERE lt.leaveBalance.id = :b", Long.class)
                .setParameter("b", balanceId).getSingleResult());
    }

    private static LeaveBalance balance(Organization org, Employee employee, LeavePolicy policy, int year,
                                        double carried) {
        LeaveBalance balance = new LeaveBalance();
        balance.setOrganization(org);
        balance.setEmployee(employee);
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(carried);
        balance.setCarryForwardFromPrevious(carried);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        // Stamped as calculated through December: the accrual service's read check skips the row,
        // whatever month the suite runs in.
        balance.setLastCalculatedAt(LocalDateTime.now());
        balance.setLastCalculationMonth(12);
        balance.setCreatedAt(LocalDateTime.now());
        return balance;
    }

    private static LeaveRequest request(Organization org, Employee employee, LeavePolicy policy, String number,
                                        LocalDate start, LocalDate end, double days, LeaveStatus status) {
        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber(number);
        request.setEmployee(employee);
        request.setOrganization(org);
        request.setLeavePolicy(policy);
        request.setStartDate(start);
        request.setEndDate(end);
        request.setTotalDays(days);
        request.setReason("Personal");
        request.setStatus(status);
        request.setCreatedAt(LocalDateTime.now());
        request.setUpdatedAt(LocalDateTime.now());
        return request;
    }
}
