package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.organization.Organization;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression tests for issues #1118 to #1121: a balance's figures must come out the same however
 * the reads, approvals and corrections around it are ordered in time.
 *
 * <p>The read path ({@link LeaveBalanceService#getOrCalculateBalance}) runs for real over a real
 * {@link LeaveAccrualService} with a movable clock. The repositories are mocks backed by in-memory
 * state: the ledger is a list that save appends to (stamping the creation time from the clock, as
 * Hibernate would), balance rows are keyed by year, and attendance and approved leave are lists a
 * test edits between reads. That keeps the queries the services issue honest while letting each
 * test walk the calendar.
 */
class LeaveAccrualLifecycleTest {

    private static final long ORG = 42L;
    private static final long EMPLOYEE = 7L;
    private static final long POLICY = 3L;

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    // --- #1118: a future-year preview -------------------------------------------------------

    @Test
    void aDecemberPreviewOfNextYearDoesNotSuppressThatYearsAccrual() {
        World world = new World(policy(1.5, null), LocalDate.of(2025, 12, 15));

        LeaveBalance preview = world.read(2026);
        assertThat(preview.getAccrued()).isEqualTo(0.0);
        // The old code stamped month 12 here, and every 2026 read then skipped recalculation.
        assertThat(preview.getLastCalculationMonth()).isEqualTo(0);

        world.today(LocalDate.of(2026, 1, 20));
        assertThat(world.read(2026).getAccrued()).isEqualTo(1.5);

        world.today(LocalDate.of(2026, 2, 10));
        assertThat(world.read(2026).getAccrued()).isEqualTo(3.0);
        assertThat(world.accrualRows(2026, 1)).hasSize(1);
        assertThat(world.accrualSum(2026, 1)).isEqualTo(1.5);
    }

    @Test
    void aRowStampedByTheOldPreviewIsRepairedOnTheNextRead() {
        World world = new World(policy(1.5, null), LocalDate.of(2026, 3, 5));
        LeaveBalance stamped = world.existingRow(2026, 0.0, 0.0, 0.0);
        stamped.setLastCalculationMonth(12);
        stamped.setLastCalculatedAt(LocalDateTime.of(2025, 12, 15, 10, 0));

        LeaveBalance read = world.read(2026);

        // January and February posted, March estimated.
        assertThat(read.getAccrued()).isEqualTo(4.5);
        assertThat(world.accrualSum(2026, 1)).isEqualTo(1.5);
        assertThat(world.accrualSum(2026, 2)).isEqualTo(1.5);
        assertThat(world.accrualRows(2026, 3)).isEmpty();
    }

    // --- #1119: partial-month accrual ------------------------------------------------------

    /** March 2026 has 22 weekdays, so a rate of 22 makes the month's credit equal its effective days. */
    private static final double MARCH_RATE = 22.0;

    private double marchCreditWhenFirstReadOn(LocalDate... earlyReads) {
        World world = new World(policy(MARCH_RATE, null), earlyReads.length > 0
                ? earlyReads[0] : LocalDate.of(2026, 4, 2));
        // Attendance arrives day by day: by the 3rd, one day is recorded; by the close, eleven.
        for (LocalDate read : earlyReads) {
            world.today(read);
            world.presentDaysUpTo(LocalDate.of(2026, 3, 1), read.minusDays(1), 11);
            world.read(2026);
        }
        world.presentDaysUpTo(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 11);
        world.today(LocalDate.of(2026, 4, 2));
        world.read(2026);
        // A forced recalculation repeats the work and must not post again.
        world.forceRecalculation(2026);
        return world.accrualSum(2026, 3);
    }

    @Test
    void finalCreditForAMonthDoesNotDependOnWhenItWasFirstRead() {
        double readBeforeAnyAttendance = marchCreditWhenFirstReadOn(LocalDate.of(2026, 3, 1));
        double readAfterOneDay = marchCreditWhenFirstReadOn(LocalDate.of(2026, 3, 3));
        double readOnlyAtMonthEnd = marchCreditWhenFirstReadOn();

        // Old behaviour: 22 (full credit locked before attendance), 1 (one day out of 22 locked),
        // 11 respectively.
        assertThat(readBeforeAnyAttendance).isEqualTo(11.0);
        assertThat(readAfterOneDay).isEqualTo(11.0);
        assertThat(readOnlyAtMonthEnd).isEqualTo(11.0);
    }

    @Test
    void theMonthInProgressIsAnEstimateAndIsNeverWrittenToTheLedger() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 3, 1));

        LeaveBalance balance = world.read(2026);

        // January and February posted in full (no attendance), March estimated but not posted.
        assertThat(world.accrualRows(2026, 3)).isEmpty();
        assertThat(balance.getAccrued()).isEqualTo(66.0);
    }

    @Test
    void aMonthLockedInByTheOldCodeIsReconciledOnceAfterItCloses() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2));
        LeaveBalance row = world.existingRow(2026, 0.0, 0.0, 0.0);
        row.setLastCalculationMonth(3);
        row.setLastCalculatedAt(LocalDateTime.of(2026, 3, 1, 9, 0));
        for (int month = 1; month <= 2; month++) {
            world.ledgerRow(row, TransactionType.ACCRUAL, MARCH_RATE, 2026, month,
                    LocalDateTime.of(2026, month + 1, 1, 9, 0));
        }
        // Written on 1 March, before any attendance: full credit frozen by the old code.
        world.ledgerRow(row, TransactionType.ACCRUAL, MARCH_RATE, 2026, 3, LocalDateTime.of(2026, 3, 1, 9, 0));
        world.presentDaysUpTo(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 11);

        world.read(2026);
        world.forceRecalculation(2026);
        world.forceRecalculation(2026);

        assertThat(world.accrualSum(2026, 3)).isEqualTo(11.0);
        // The original row plus exactly one correcting row, dated after the close.
        assertThat(world.accrualRows(2026, 3)).hasSize(2);
        // Months finalized after their close are left as they stand.
        assertThat(world.accrualRows(2026, 1)).hasSize(1);
    }

    @Test
    void attendanceCorrectedAfterClosePostsOnlyTheDifference() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2));
        world.presentDaysUpTo(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 11);
        world.read(2026);
        world.today(LocalDate.of(2026, 4, 5));
        world.attendance.getFirst().setStatus(AttendanceStatus.ABSENT);
        world.attendance.getFirst().setUpdatedAt(LocalDateTime.of(2026, 4, 4, 10, 0));
        world.forceRecalculation(2026);
        world.forceRecalculation(2026);
        assertThat(world.accrualSum(2026, 3)).isEqualTo(10.0);
        assertThat(world.accrualRows(2026, 3)).hasSize(2);
    }

    // --- #1120: carry-forward expiry ---------------------------------------------------------

    private World worldWithFiveCarriedDays(LocalDate today) {
        LeavePolicy policy = policy(1.0, null);
        policy.setCarryForwardLimit(10.0);
        policy.setCarryForwardExpiryMonths(3); // usable through 31 March, gone on 1 April
        World world = new World(policy, today);
        LeaveBalance previous = world.existingRow(2025, 0.0, 5.0, 0.0);
        previous.setLastCalculatedAt(LocalDateTime.of(2026, 1, 2, 9, 0));
        previous.setLastCalculationMonth(12);
        world.ledgerRow(previous, TransactionType.ACCRUAL, 5.0, 2025, 12, LocalDateTime.of(2026, 1, 2, 9, 0));
        return world;
    }

    @Test
    void bookingOnTheExpiryDateCannotSpendUncommittedCarry() {
        var requests = org.mockito.Mockito.mock(LeaveRequestRepository.class);
        var validator = new LeaveRequestValidator(requests, null, null);
        var balance = new org.tornotron.echno_backend.leave.dto.LeaveBalanceDto();
        LocalDate expiry = LocalDate.of(2026, 4, 1);
        balance.setCarryForwardExpiryDate(expiry);
        balance.setCarryForwardFromPrevious(5.0);
        balance.setBookable(7.0);
        org.mockito.Mockito.when(requests.committedBeforeExpiry(1L, 2L, 2026, expiry)).thenReturn(2.0);
        LocalDate march = expiry.minusDays(1);
        assertThat(validator.bookableOn(balance, 1L, 2L, march, march)).isEqualTo(7.0);
        assertThat(validator.bookableOn(balance, 1L, 2L, expiry, march)).isEqualTo(4.0);
        balance.setBookable(4.0);
        assertThat(validator.bookableOn(balance, 1L, 2L, expiry, expiry)).isEqualTo(4.0);
    }

    @Test
    void unusedCarriedCreditExpiresAndNewAccrualIsKept() {
        World world = worldWithFiveCarriedDays(LocalDate.of(2026, 3, 15));
        world.approve(LocalDate.of(2026, 2, 10), 2.0);

        LeaveBalance before = world.read(2026);
        assertThat(before.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(before.getCarryForwardExpiryDate()).isEqualTo(LocalDate.of(2026, 4, 1));
        // 5 carried + 3 accrued (Jan, Feb, March estimate) - 2 used
        assertThat(before.getAvailableBalance()).isEqualTo(6.0);
        assertThat(before.getBookableBalance()).isEqualTo(6.0);
        assertThat(world.rows(2026, TransactionType.EXPIRY)).isEmpty();

        world.today(LocalDate.of(2026, 4, 1));
        LeaveBalance after = world.read(2026);
        world.forceRecalculation(2026);

        // The 2 days taken in February drew on the carry, so 3 carried days expire; the 4 days
        // accrued this year (January to March, April estimate) stay.
        assertThat(world.sum(2026, TransactionType.EXPIRY)).isEqualTo(-3.0);
        assertThat(world.rows(2026, TransactionType.EXPIRY)).hasSize(1);
        assertThat(after.getOpeningBalance()).isEqualTo(2.0);
        assertThat(after.getAvailableBalance()).isEqualTo(4.0);
        assertThat(after.getBookableBalance()).isEqualTo(4.0);
    }

    @Test
    void cancellingLeaveThatUsedTheCarryExpiresTheReleasedCreditToo() {
        World world = worldWithFiveCarriedDays(LocalDate.of(2026, 4, 2));
        world.approve(LocalDate.of(2026, 2, 10), 2.0);
        world.read(2026);
        assertThat(world.sum(2026, TransactionType.EXPIRY)).isEqualTo(-3.0);

        world.cancelAll();
        LeaveBalance after = world.forceRecalculation(2026);
        world.forceRecalculation(2026);

        assertThat(world.sum(2026, TransactionType.EXPIRY)).isEqualTo(-5.0);
        assertThat(world.rows(2026, TransactionType.EXPIRY)).hasSize(2);
        assertThat(after.getOpeningBalance()).isEqualTo(0.0);
        assertThat(after.getAvailableBalance()).isEqualTo(4.0);
    }

    @Test
    void leaveTakenAfterTheExpiryDateDoesNotSaveTheCarry() {
        World world = worldWithFiveCarriedDays(LocalDate.of(2026, 4, 20));
        world.approve(LocalDate.of(2026, 4, 13), 2.0);

        LeaveBalance balance = world.read(2026);

        assertThat(world.sum(2026, TransactionType.EXPIRY)).isEqualTo(-5.0);
        // 0 carried left + 4 accrued - 2 used
        assertThat(balance.getAvailableBalance()).isEqualTo(2.0);
    }

    // --- #1121: opening balance after prior-year corrections ----------------------------------

    private LeavePolicy carryPolicy() {
        LeavePolicy policy = policy(1.0, null);
        policy.setCarryForwardLimit(10.0);
        return policy;
    }

    @Test
    void openingCarryFollowsALatePriorYearApproval() {
        World early = new World(carryPolicy(), LocalDate.of(2026, 1, 10));
        LeaveBalance previous = early.existingRow(2025, 0.0, 12.0, 4.0);
        previous.setLastCalculatedAt(LocalDateTime.of(2026, 1, 2, 9, 0));
        previous.setLastCalculationMonth(12);
        early.approve(LocalDate.of(2025, 6, 2), 4.0);

        assertThat(early.read(2026).getOpeningBalance()).isEqualTo(8.0);

        // A December request approved late, the way LeaveApprovalService posts it: in place.
        early.approve(LocalDate.of(2025, 12, 22), 3.0);
        previous.setUsed(7.0);
        early.today(LocalDate.of(2026, 1, 11));
        LeaveBalance reconciled = early.read(2026);
        early.forceRecalculation(2026);

        assertThat(reconciled.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(reconciled.getOpeningBalance()).isEqualTo(5.0);
        assertThat(early.sum(2026, TransactionType.CARRY_FORWARD)).isEqualTo(5.0);
        assertThat(early.rows(2026, TransactionType.CARRY_FORWARD)).hasSize(2);

        // The twin whose new year was opened only after the approval lands on the same figure.
        World late = new World(carryPolicy(), LocalDate.of(2026, 1, 11));
        LeaveBalance twinPrevious = late.existingRow(2025, 0.0, 12.0, 7.0);
        twinPrevious.setLastCalculatedAt(LocalDateTime.of(2026, 1, 2, 9, 0));
        twinPrevious.setLastCalculationMonth(12);
        late.approve(LocalDate.of(2025, 6, 2), 4.0);
        late.approve(LocalDate.of(2025, 12, 22), 3.0);

        assertThat(late.read(2026).getOpeningBalance()).isEqualTo(reconciled.getOpeningBalance());
    }

    @Test
    void aPriorYearOpenedAfterTheNewYearIsPickedUpAndTheLimitApplies() {
        World world = new World(carryPolicy(), LocalDate.of(2026, 1, 10));

        // No 2025 row: nothing is invented.
        assertThat(world.read(2026).getOpeningBalance()).isEqualTo(0.0);

        // 2025 is opened later and accrues its twelve months; the carry is capped at ten.
        world.read(2025);
        world.today(LocalDate.of(2026, 2, 3));
        LeaveBalance reconciled = world.read(2026);

        World twin = new World(carryPolicy(), LocalDate.of(2026, 1, 11));
        twin.read(2025);
        LeaveBalance twinBalance = twin.read(2026);

        assertThat(reconciled.getOpeningBalance()).isEqualTo(10.0);
        assertThat(twinBalance.getOpeningBalance()).isEqualTo(10.0);
        assertThat(world.sum(2026, TransactionType.CARRY_FORWARD)).isEqualTo(10.0);
    }

    @Test
    void aPriorYearLastCalculatedBeforeItClosedIsFinalizedBeforeItIsCarried() {
        World world = new World(carryPolicy(), LocalDate.of(2025, 12, 10));
        LeaveBalance previous = world.read(2025);
        // December was still in progress: an estimate, not a ledger row.
        assertThat(world.accrualRows(2025, 12)).isEmpty();
        assertThat(previous.getAccrued()).isEqualTo(12.0);

        world.today(LocalDate.of(2026, 1, 5));
        world.read(2026);

        assertThat(world.accrualSum(2025, 12)).isEqualTo(1.0);
        assertThat(world.read(2026).getOpeningBalance()).isEqualTo(10.0);
    }

    // --- fixture -----------------------------------------------------------------------------

    private static LeavePolicy policy(Double ratePerMonth, Double annualQuota) {
        Organization organization = new Organization();
        organization.setId(ORG);
        LeavePolicy policy = new LeavePolicy();
        policy.setId(POLICY);
        policy.setOrganization(organization);
        policy.setAccrualRatePerMonth(ratePerMonth);
        policy.setAnnualQuota(annualQuota);
        return policy;
    }

    /** A clock a test can move between reads. */
    private static final class MovableClock extends Clock {
        private Instant instant;

        MovableClock(LocalDate today) {
            set(today);
        }

        void set(LocalDate today) {
            instant = LocalDateTime.of(today, LocalTime.NOON).toInstant(ZoneOffset.UTC);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }

    private record Approved(LocalDate start, double days) {}

    /** One employee and one policy, with the repositories backed by in-memory state. */
    private static final class World {
        private final MovableClock clock;
        private final Employee employee;
        private final LeavePolicy policy;
        private final Map<Integer, LeaveBalance> balances = new HashMap<>();
        private final List<LeaveTransaction> ledger = new ArrayList<>();
        private final List<Attendance> attendance = new ArrayList<>();
        private final List<Approved> approved = new ArrayList<>();
        private final LeaveBalanceService balanceService;
        private long nextId = 1;

        World(LeavePolicy policy, LocalDate today) {
            this.clock = new MovableClock(today);
            this.policy = policy;
            Organization organization = policy.getOrganization();
            employee = new Employee();
            employee.setId(EMPLOYEE);
            employee.setOrganization(organization);
            employee.setGender("Male");
            employee.setJoiningDate(LocalDateTime.of(2020, 1, 6, 9, 0));

            LeaveBalanceRepository balanceRepository = mock(LeaveBalanceRepository.class);
            LeaveTransactionRepository transactionRepository = mock(LeaveTransactionRepository.class);
            LeaveRequestRepository requestRepository = mock(LeaveRequestRepository.class);
            AttendanceRepository attendanceRepository = mock(AttendanceRepository.class);
            LeavePolicyRepository policyRepository = mock(LeavePolicyRepository.class);
            EmployeeRepository employeeRepository = mock(EmployeeRepository.class);

            when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(eq(EMPLOYEE), eq(POLICY), anyInt()))
                    .thenAnswer(call -> Optional.ofNullable(balances.get(call.<Integer>getArgument(2))));
            when(balanceRepository.save(any(LeaveBalance.class))).thenAnswer(call -> {
                LeaveBalance balance = call.getArgument(0);
                if (balance.getId() == null) {
                    balance.setId(nextId++);
                }
                balances.put(balance.getYear(), balance);
                return balance;
            });

            when(transactionRepository.save(any(LeaveTransaction.class))).thenAnswer(call -> {
                LeaveTransaction row = call.getArgument(0);
                row.setId(nextId++);
                if (row.getCreatedAt() == null) {
                    row.setCreatedAt(LocalDateTime.now(clock));
                }
                ledger.add(row);
                return row;
            });
            when(transactionRepository.existsByLeaveBalanceIdAndTransactionTypeAndReferenceMonthAndReferenceYear(
                    anyLong(), any(), any(), any())).thenAnswer(call -> !rowsFor(
                    call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)).isEmpty());
            when(transactionRepository.findByBalanceAndTypeAndMonthYear(anyLong(), any(), any(), any()))
                    .thenAnswer(call -> rowsFor(
                            call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
            when(transactionRepository.sumDaysByBalanceAndType(anyLong(), any())).thenAnswer(call -> ledger.stream()
                    .filter(row -> row.getLeaveBalance().getId().equals(call.getArgument(0))
                            && row.getTransactionType() == call.getArgument(1))
                    .mapToDouble(LeaveTransaction::getDays).sum());
            when(transactionRepository.sumAdjustmentCredits(anyLong())).thenReturn(0.0);
            when(transactionRepository.sumAdjustmentDebits(anyLong())).thenReturn(0.0);

            when(requestRepository.sumApprovedDaysByEmployeePolicyYear(eq(EMPLOYEE), eq(POLICY), anyInt()))
                    .thenAnswer(call -> approved.stream()
                            .filter(a -> a.start().getYear() == call.<Integer>getArgument(2))
                            .mapToDouble(Approved::days).sum());
            when(requestRepository.sumApprovedDaysByEmployeePolicyYearStartingBefore(
                    eq(EMPLOYEE), eq(POLICY), anyInt(), any())).thenAnswer(call -> approved.stream()
                    .filter(a -> a.start().getYear() == call.<Integer>getArgument(2)
                            && a.start().isBefore(call.getArgument(3)))
                    .mapToDouble(Approved::days).sum());
            when(requestRepository.sumPendingDaysByEmployeePolicyYear(anyLong(), anyLong(), anyInt()))
                    .thenReturn(0.0);

            when(attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(eq(EMPLOYEE), any(), any()))
                    .thenAnswer(call -> {
                        LocalDate from = call.getArgument(1);
                        LocalDate to = call.getArgument(2);
                        return attendance.stream()
                                .filter(a -> !a.getAttendanceDate().isBefore(from) && !a.getAttendanceDate().isAfter(to))
                                .toList();
                    });

            when(employeeRepository.findByIdAndOrganizationId(EMPLOYEE, ORG)).thenReturn(Optional.of(employee));
            when(policyRepository.findByIdAndOrganization_Id(POLICY, ORG)).thenReturn(Optional.of(policy));

            LeaveAccrualService accrualService = new LeaveAccrualService(
                    balanceRepository, transactionRepository, requestRepository, attendanceRepository, clock);
            balanceService = new LeaveBalanceService(balanceRepository, policyRepository, transactionRepository,
                    employeeRepository, mock(LeaveTransactionMapper.class), mock(LeaveBalanceMapper.class),
                    accrualService);
            TenantContext.setCurrentOrgId(ORG);
        }

        private List<LeaveTransaction> rowsFor(Long balanceId, TransactionType type, Integer month, Integer year) {
            return ledger.stream()
                    .filter(row -> row.getLeaveBalance().getId().equals(balanceId)
                            && row.getTransactionType() == type
                            && month.equals(row.getReferenceMonth())
                            && year.equals(row.getReferenceYear()))
                    .toList();
        }

        void today(LocalDate today) {
            clock.set(today);
        }

        LeaveBalance read(int year) {
            balanceService.getOrCalculateBalance(EMPLOYEE, POLICY, year);
            return balances.get(year);
        }

        LeaveBalance forceRecalculation(int year) {
            balanceService.recalculateBalance(EMPLOYEE, POLICY, year);
            return balances.get(year);
        }

        LeaveBalance existingRow(int year, double opening, double accrued, double used) {
            LeaveBalance balance = new LeaveBalance();
            balance.setId(nextId++);
            balance.setEmployee(employee);
            balance.setOrganization(employee.getOrganization());
            balance.setLeavePolicy(policy);
            balance.setYear(year);
            balance.setOpeningBalance(opening);
            balance.setAccrued(accrued);
            balance.setUsed(used);
            balance.setPending(0.0);
            balance.setCarryForwardFromPrevious(0.0);
            balances.put(year, balance);
            return balance;
        }

        void ledgerRow(LeaveBalance balance, TransactionType type, double days, int year, int month,
                       LocalDateTime createdAt) {
            LeaveTransaction row = new LeaveTransaction();
            row.setId(nextId++);
            row.setLeaveBalance(balance);
            row.setEmployee(employee);
            row.setTransactionType(type);
            row.setDays(days);
            row.setReferenceMonth(month);
            row.setReferenceYear(year);
            row.setTransactionDate(LocalDate.of(year, month, 1));
            row.setCreatedAt(createdAt);
            ledger.add(row);
        }

        /** Records PRESENT on the first {@code limit} weekdays from {@code from} through {@code to}. */
        void presentDaysUpTo(LocalDate from, LocalDate to, int limit) {
            attendance.clear();
            for (LocalDate day = from; !day.isAfter(to) && attendance.size() < limit; day = day.plusDays(1)) {
                if (day.getDayOfWeek().getValue() <= 5) {
                    attendance.add(Attendance.builder()
                            .attendanceDate(day)
                            .status(AttendanceStatus.PRESENT)
                            .build());
                }
            }
        }

        void approve(LocalDate start, double days) {
            approved.add(new Approved(start, days));
        }

        void cancelAll() {
            approved.clear();
        }

        List<LeaveTransaction> accrualRows(int year, int month) {
            LeaveBalance balance = balances.get(year);
            return balance == null ? List.of() : rowsFor(balance.getId(), TransactionType.ACCRUAL, month, year);
        }

        double accrualSum(int year, int month) {
            return LeaveDays.round(accrualRows(year, month).stream().mapToDouble(LeaveTransaction::getDays).sum());
        }

        List<LeaveTransaction> rows(int year, TransactionType type) {
            LeaveBalance balance = balances.get(year);
            return ledger.stream()
                    .filter(row -> row.getLeaveBalance() == balance && row.getTransactionType() == type)
                    .toList();
        }

        double sum(int year, TransactionType type) {
            return LeaveDays.round(rows(year, type).stream().mapToDouble(LeaveTransaction::getDays).sum());
        }
    }
}
