package org.tornotron.echno_backend.leave;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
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

/** Unit tests for accrual timing with a movable clock and mocked repositories. */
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
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2), true);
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
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2), true);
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

    @Test
    void ordinaryReadsNeverReopenPriorYearsOrRestatePostedCredits() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2));
        LeaveBalance closed = world.existingRow(2025, 0.0, 8.0, 0.0);
        closed.setLastCalculatedAt(LocalDateTime.of(2025, 12, 2, 9, 0));
        assertThat(world.read(2025).getAccrued()).isEqualTo(8.0);
        assertThat(world.ledger).isEmpty();
        LeaveBalance current = world.existingRow(2026, 0.0, 0.0, 0.0);
        world.ledgerRow(current, TransactionType.ACCRUAL, 3.0, 2026, 3, LocalDateTime.of(2026, 3, 3, 9, 0));
        world.read(2026);
        assertThat(world.accrualSum(2026, 3)).isEqualTo(3.0);
    }

    @Test
    void estimateRefreshesOnTheNextDay() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 3, 3));
        LocalDate start = LocalDate.of(2026, 3, 1);
        world.presentDaysUpTo(start, start.plusDays(2), 1);
        double first = world.read(2026).getAccrued();
        world.today(start.plusDays(3));
        world.presentDaysUpTo(start, start.plusDays(3), 2);
        assertThat(world.read(2026).getAccrued()).isEqualTo(first + 1);
        assertThat(world.accrualRows(2026, 3)).isEmpty();
    }

    @Test
    void januaryClosesDecemberOnceBeforeTakingCarryEvenAfterAPreview() {
        for (boolean preview : List.of(false, true)) {
            // December 2026 has 23 weekdays. Only the December credit should change.
            World world = new World(policy(23.0, null), LocalDate.of(2026, 12, 20), true);
            world.employee.setJoiningDate(LocalDateTime.of(2026, 11, 1, 0, 0));
            LocalDate december = LocalDate.of(2026, 12, 1);
            world.presentDaysUpTo(december, december.plusDays(19), 5);
            assertThat(world.read(2026).getAccrued()).isEqualTo(28.0);
            if (preview) {
                assertThat(world.read(2027).getOpeningBalance()).isEqualTo(28.0);
            }
            world.presentDaysUpTo(december, december.plusDays(30), 15);
            world.today(LocalDate.of(2027, 1, 2));
            assertThat(world.read(2027).getOpeningBalance()).isEqualTo(38.0);
            assertThat(world.read(2027).getCarryForwardFromPrevious()).isEqualTo(38.0);
            assertThat(world.accrualSum(2026, 12)).isEqualTo(15.0);
            assertThat(world.accrualRows(2026, 12)).hasSize(1);
            assertThat(world.accrualRows(2026, 11)).hasSize(1);
        }
    }

    @Test
    void midnightDuringAttendanceLookupDoesNotMarkDecemberClosed() {
        World world = new World(policy(1.5, null), LocalDate.of(2026, 12, 31));
        world.employee.setJoiningDate(LocalDateTime.of(2026, 12, 1, 9, 0));
        world.onAttendanceRead = () -> world.today(LocalDate.of(2027, 1, 1));
        LeaveBalance december = world.read(2026);
        assertThat(december.getLastCalculatedAt().toLocalDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(world.accrualRows(2026, 12)).isEmpty();
        assertThat(world.read(2027).getOpeningBalance()).isEqualTo(1.5);
        world.read(2027);
        assertThat(world.accrualRows(2026, 12)).hasSize(1);
    }

    @Test
    void fractionalRepairsAgreeWithTheLedgerOnTheFirstAndSubsequentReads() {
        World world = new World(policy(1.5, null), LocalDate.of(2026, 5, 2), true);
        LeaveBalance balance = world.existingRow(2026, 0.0, 0.0, 0.0);
        for (int month : List.of(1, 3, 4)) {
            world.ledgerRow(balance, TransactionType.ACCRUAL, 1.5, 2026, month,
                    LocalDateTime.of(2026, month, 1, 9, 0));
            world.attendance.add(Attendance.builder().attendanceDate(LocalDate.of(2026, month, 2))
                    .status(AttendanceStatus.PRESENT).build());
        }
        assertThat(world.read(2026).getAccrued()).isEqualTo(3.21);
        assertThat(world.forceRecalculation(2026).getAccrued()).isEqualTo(3.21);
        for (int month : List.of(1, 3, 4)) {
            assertThat(world.accrualSum(2026, month)).isEqualTo(0.07);
            assertThat(world.accrualRows(2026, month)).hasSize(2);
        }
    }

    @Test
    void deletionAfterPostingIsRepairedOnceOnlyWhenEnabled() {
        for (boolean repair : List.of(false, true)) {
            World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2), repair);
            world.presentDaysUpTo(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 11);
            world.read(2026);
            world.attendance.removeFirst();
            world.today(LocalDate.of(2026, 4, 4));
            world.forceRecalculation(2026);
            world.forceRecalculation(2026);
            assertThat(world.accrualSum(2026, 3)).isEqualTo(repair ? 10.0 : 11.0);
            assertThat(world.accrualRows(2026, 3)).hasSize(repair ? 2 : 1);
        }
    }

    @Test
    void failedAttendanceLookupCannotRepairAPostedMonthToFullCredit() {
        World world = new World(policy(MARCH_RATE, null), LocalDate.of(2026, 4, 2), true);
        world.employee.setJoiningDate(LocalDateTime.of(2026, 3, 1, 9, 0));
        world.presentDaysUpTo(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), 11);
        world.read(2026);
        world.onAttendanceRead = () -> { throw new IllegalStateException("attendance unavailable"); };
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.forceRecalculation(2026))
                .isInstanceOf(IllegalStateException.class).hasMessage("attendance unavailable");
        assertThat(world.accrualSum(2026, 3)).isEqualTo(11.0);
        assertThat(world.accrualRows(2026, 3)).hasSize(1);
    }

    @Test
    void firstHistoricalReadInitializesOnceAndKeepsCalculatedHistoryClosed() {
        World world = new World(policy(1.5, 18.0), LocalDate.of(2026, 2, 2));
        world.approved.add(new Approved(LocalDate.of(2025, 3, 1), 2.0));
        world.pending = 0.5;
        LeaveBalance balance = world.read(2025);
        assertThat(balance.getAccrued()).isEqualTo(18.0);
        assertThat(balance.getUsed()).isEqualTo(2.0);
        assertThat(balance.getPending()).isEqualTo(0.5);
        assertThat(world.ledger).hasSize(12);
        world.today(LocalDate.of(2026, 3, 2));
        world.pending = 0.0;
        assertThat(world.read(2025).getPending()).isEqualTo(0.5);
        assertThat(world.ledger).hasSize(12);
    }

    @Test
    void halfCentRepairConvergesAcrossRepeatedRebuilds() {
        checkRepair(0.12, 0.125, 0.13, 0.33);
    }

    @Test
    void halfCentRepairMatchesPreviewWithAnUnchangedCurrentMonth() {
        checkRepair(0.14, 0.145, 0.15, 0.35);
    }

    private void checkRepair(double posted, double rate, double repaired, double total) {
        World world = new World(policy(rate, 12.0), LocalDate.of(2026, 2, 2), true);
        LeaveBalance balance = world.existingRow(2026, 0.0, 0.0, 0.0);
        world.ledgerRow(balance, TransactionType.ACCRUAL, posted, 2026, 1, LocalDateTime.of(2026, 1, 3, 9, 0));
        world.ledgerRow(balance, TransactionType.ACCRUAL, 0.20, 2026, 2, LocalDateTime.of(2026, 2, 1, 9, 0));
        for (int pass = 0; pass < 3; pass++) {
            assertThat(world.forceRecalculation(2026).getAccrued()).isEqualTo(total);
            assertThat(world.accrualSum(2026, 1)).isEqualTo(repaired);
            assertThat(world.accrualRows(2026, 1)).hasSize(2);
            assertThat(world.accrualRows(2026, 2)).hasSize(1);
        }
    }

    @Test
    void ordinaryPostingKeepsSubCentPrecisionDuringRepair() {
        World world = new World(policy(0.125, 12.0), LocalDate.of(2026, 3, 2), true);
        world.read(2026);
        world.forceRecalculation(2026);
        assertThat(world.accrualRows(2026, 1)).extracting(LeaveTransaction::getDays).containsExactly(0.125);
    }

    @Test
    void crossingMidnightDuringARebuildLeavesThePreviewEligibleForRollover() {
        World world = new World(policy(1.0, null), LocalDate.of(2026, 12, 31));
        world.read(2026);
        LeaveBalance preview = world.read(2027);
        preview.setOpeningBalance(2.0);
        world.clock.advanceAfterRead = LocalDate.of(2027, 1, 1);
        assertThat(world.forceRecalculation(2027).getLastCalculationMonth()).isZero();
        assertThat(world.read(2027).getOpeningBalance()).isEqualTo(12.0);
        assertThat(world.accrualRows(2026, 12)).hasSize(1);
    }

    @Test
    void quotaDerivedRateDoesNotRoundDownAtHalfACent() {
        World world = new World(policy(null, 0.42), LocalDate.of(2026, 6, 2), true);
        world.employee.setJoiningDate(LocalDateTime.of(2026, 5, 1, 9, 0));
        world.presentDaysUpTo(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31), 3);
        LeaveBalance row = world.existingRow(2026, 0, 0, 0);
        world.ledgerRow(row, TransactionType.ACCRUAL, 0.01, 2026, 5, LocalDateTime.of(2026, 5, 2, 9, 0));
        world.ledgerRow(row, TransactionType.ACCRUAL, 0.20, 2026, 6, LocalDateTime.of(2026, 6, 1, 9, 0));
        assertThat(world.forceRecalculation(2026).getAccrued()).isEqualTo(0.21);
        assertThat(world.accrualRows(2026, 5)).hasSize(1);
    }

    @Test
    void repairingAHalfCentToZeroClearsTheRawPostingOnce() {
        World world = new World(policy(0.0, 0.0), LocalDate.of(2026, 2, 2), true);
        LeaveBalance row = world.existingRow(2026, 0, 0.01, 0);
        world.ledgerRow(row, TransactionType.ACCRUAL, 0.005, 2026, 1, LocalDateTime.of(2026, 1, 3, 9, 0));
        for (int pass = 0; pass < 3; pass++) {
            assertThat(world.forceRecalculation(2026).getAccrued()).isZero();
            assertThat(world.accrualRows(2026, 1)).extracting(LeaveTransaction::getDays)
                    .containsExactly(0.005, -0.005);
        }
    }

    @Test
    void successiveCorrectionsAdvanceThePostedBalance() {
        World world = new World(policy(1.0, null), LocalDate.of(2026, 3, 1), true);
        LeaveBalance row = world.existingRow(2026, 17, 4, 0);
        for (int month = 1; month <= 2; month++) {
            world.ledgerRow(row, TransactionType.ACCRUAL, 2, 2026, month, LocalDateTime.of(2026, month, 1, 9, 0));
        }
        world.forceRecalculation(2026);
        assertThat(world.ledger.subList(2, 4)).extracting(LeaveTransaction::getBalanceBefore)
                .containsExactly(21.0, 20.0);
        assertThat(world.ledger.subList(2, 4)).extracting(LeaveTransaction::getBalanceAfter)
                .containsExactly(20.0, 19.0);
    }

    @Test
    void closingTheLastMonthExcludesItsEstimateFromHistory() {
        World world = new World(policy(15.0, null), LocalDate.of(2027, 1, 1));
        world.employee.setJoiningDate(LocalDateTime.of(2026, 11, 1, 9, 0));
        LeaveBalance prior = world.existingRow(2026, 0, 28, 0);
        world.ledgerRow(prior, TransactionType.ACCRUAL, 23, 2026, 11, LocalDateTime.of(2026, 12, 1, 9, 0));
        world.read(2027);
        LeaveTransaction close = world.accrualRows(2026, 12).getFirst();
        assertThat(close.getBalanceBefore()).isEqualTo(23.0);
        assertThat(close.getBalanceAfter()).isEqualTo(38.0);
    }

    @Test
    void quotaCapsHistoryWithoutDiscardingRawCredits() {
        World world = new World(policy(8.0, 12.0), LocalDate.of(2026, 4, 2));
        assertThat(world.read(2026).getAccrued()).isEqualTo(12.0);
        assertThat(world.ledger).extracting(LeaveTransaction::getDays).containsExactly(8.0, 8.0, 8.0);
        assertThat(world.ledger).extracting(LeaveTransaction::getBalanceBefore).containsExactly(0.0, 8.0, 12.0);
        assertThat(world.ledger).extracting(LeaveTransaction::getBalanceAfter).containsExactly(8.0, 12.0, 12.0);
    }

    @Test
    void anOlderRebuildCannotReplaceANewerStampOrAccrual() {
        World world = new World(policy(1.0, null), LocalDate.of(2027, 1, 1));
        LeaveBalance current = world.read(2027);
        LocalDateTime stamp = current.getLastCalculatedAt();
        world.today(LocalDate.of(2026, 12, 31));
        assertThat(world.forceRecalculation(2027).getAccrued()).isEqualTo(1.0);
        assertThat(current.getLastCalculatedAt()).isEqualTo(stamp);
    }

    @Test
    void negativeHalfCentRepairsToPositiveTargetInOnePass() {
        World world = new World(policy(0.5, 12.0), LocalDate.of(2026, 2, 2), true);
        LeaveBalance row = world.existingRow(2026, 0, 0, 0);
        world.ledgerRow(row, TransactionType.ACCRUAL, -1.005, 2026, 1, LocalDateTime.of(2026, 1, 2, 9, 0));
        for (int i = 0; i < 3; i++) {
            world.forceRecalculation(2026);
            assertThat(world.accrualSum(2026, 1)).isEqualTo(0.5);
            assertThat(world.accrualRows(2026, 1)).hasSize(2);
        }
    }

    @Test
    void februaryCreditMatchesLedgerOnFirstCalculationAndReplay() {
        LeavePolicy march = policy(0.015384615384615384, 1.0);
        march.setLeaveYearStartMonth(3);
        World world = new World(march, LocalDate.of(2027, 3, 2), false);
        world.employee.setJoiningDate(LocalDateTime.of(2027, 2, 1, 9, 0));
        world.presentDaysUpTo(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28), 7);
        world.attendance.getFirst().setStatus(AttendanceStatus.HALF_DAY);
        world.existingRow(2027, 0, 0, 0);
        assertThat(world.forceRecalculation(2027).getAccrued()).isEqualTo(0.01);
        assertThat(world.forceRecalculation(2027).getAccrued()).isEqualTo(0.01);
        assertThat(world.accrualRows(2027, 2)).hasSize(1);
    }

    @Test
    void decimalProrationStaysBelowTheHalfCentUntilRepairRoundsIt() {
        World world = new World(policy(0.015384615384615384, 1.0), LocalDate.of(2027, 3, 2), true);
        world.presentDaysUpTo(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28), 7);
        world.attendance.getFirst().setStatus(AttendanceStatus.HALF_DAY);
        LeaveBalance row = world.existingRow(2027, 0, 0, 0);
        world.ledgerRow(row, TransactionType.ACCRUAL, 0.02, 2027, 2, LocalDateTime.of(2027, 2, 1, 9, 0));
        world.forceRecalculation(2027);
        assertThat(world.accrualSum(2027, 2)).isZero();
    }

    @Test
    void historicalReadAcrossAGapDoesNotLoseEarlierContinuousCredit() {
        World world = new World(policy(1.0, null), LocalDate.of(2028, 1, 2), false, true);
        LeaveBalance base = world.existingRow(2025, 0, 38, 0);
        base.setLastCalculatedAt(LocalDateTime.of(2026, 1, 2, 0, 0));
        assertThat(world.read(2028).getOpeningBalance()).isEqualTo(38);
        assertThat(world.read(2027).getOpeningBalance()).isEqualTo(38);
        assertThat(world.read(2028).getOpeningBalance()).isEqualTo(50);
        assertThat(world.balances).doesNotContainKey(2026);
    }

    @Test
    void futureReadSettlesHistoricalPreviewWithoutCreatingMissingCycle() {
        World world = new World(policy(1.0, null), LocalDate.of(2028, 1, 2), false, true);
        LeaveBalance base = world.existingRow(2026, 0, 38, 0);
        base.setLastCalculatedAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        LeaveBalance preview = world.existingRow(2027, 28, 0, 0);
        preview.setCarryForwardFromPrevious(28.0);
        preview.setLastCalculatedAt(LocalDateTime.of(2026, 12, 10, 0, 0));
        assertThat(world.read(2029).getOpeningBalance()).isEqualTo(50);
        assertThat(world.read(2029).getAccrued()).isZero();
        assertThat(world.balances).doesNotContainKey(2028);
    }

    @Test
    void closingCreditsEntitlementQualifiedAfterLastReadOnce() {
        LeavePolicy full = policy(null, 12.0);
        full.setAccrualMethod(org.tornotron.echno_backend.leave.enums.AccrualMethod.IN_FULL_ON_QUALIFYING);
        full.setMinServiceMonths(3);
        World world = new World(full, LocalDate.of(2026, 2, 1), false, true);
        world.employee.setJoiningDate(LocalDate.of(2026, 1, 1).atStartOfDay());
        world.existingRow(2026, 0, 0, 0).setLastCalculatedAt(LocalDateTime.of(2026, 2, 1, 9, 0));
        world.today(LocalDate.of(2027, 1, 2));
        assertThat(world.read(2027).getOpeningBalance()).isEqualTo(12);
        assertThat(world.read(2027).getOpeningBalance()).isEqualTo(12);
        assertThat(world.accrualRows(2026, 4)).hasSize(1);
    }

    @Test
    void closeSettlesAnUnreadPreviewButDoesNotRewriteSettledOpenings() {
        World world = new World(policy(1.0, null), LocalDate.of(2028, 1, 2), false, true);
        LeaveBalance base = world.existingRow(2026, 0, 38, 0);
        base.setLastCalculatedAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        LeaveBalance preview = world.existingRow(2027, 28, 0, 0);
        preview.setCarryForwardFromPrevious(28.0);
        preview.setLastCalculatedAt(LocalDateTime.of(2026, 12, 10, 0, 0));
        assertThat(world.read(2028).getOpeningBalance()).isEqualTo(50);
        assertThat(preview.getOpeningBalance()).isEqualTo(38);
        base.setAccrued(60.0);
        assertThat(world.read(2028).getOpeningBalance()).isEqualTo(50);
    }

    @Test
    void refreshingAnUnreadHistoricalSuccessorStillSettlesItsOpening() {
        World world = new World(policy(1.0, null), LocalDate.of(2028, 1, 2), false, true);
        LeaveBalance base = world.existingRow(2026, 0, 38, 0);
        base.setLastCalculatedAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        LeaveBalance preview = world.existingRow(2027, 28, 0, 0);
        preview.setCarryForwardFromPrevious(28.0);
        preview.setLastCalculatedAt(LocalDateTime.of(2026, 12, 10, 0, 0));

        world.balanceService.checkSuccessors(List.of(preview), 2026, 0, LocalDate.of(2026, 12, 30));

        assertThat(preview.getOpeningBalance()).isEqualTo(38);
        assertThat(world.read(2028).getOpeningBalance()).isEqualTo(50);
    }

    @Test
    void adjustmentDebitCannotTakeCreditBookedInALaterCycle() {
        World world = new World(policy(null, null), LocalDate.of(2026, 12, 10), false, true);
        LeaveBalance current = world.existingRow(2026, 0, 5, 0);
        current.setLastCalculatedAt(LocalDateTime.of(2026, 12, 10, 9, 0));
        current.setLastCalculationMonth(12);
        LeaveBalance next = world.existingRow(2027, 5, 0, 0);
        next.setCarryForwardFromPrevious(5.0);
        next.setPending(4.0);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> world.adjust(-2.0))
                .hasMessageContaining("following cycle");
        assertThat(current.getUsed()).isZero();
        assertThat(world.ledger).isEmpty();

        world.adjust(-1.0);
        assertThat(current.getUsed()).isEqualTo(1.0);
    }

    @Test
    void switchingReconciliationOffKeepsTheCarryLedgerCompleteAtRollover() {
        World world = new World(policy(null, null), LocalDate.of(2027, 1, 2));
        LeaveBalance previous = world.existingRow(2026, 0, 3, 0);
        previous.setLastCalculatedAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        LeaveBalance preview = world.existingRow(2027, 5, 0, 0);
        preview.setCarryForwardFromPrevious(5.0);
        preview.setLastCalculatedAt(LocalDateTime.of(2026, 12, 10, 0, 0));
        world.ledgerRow(preview, TransactionType.CARRY_FORWARD, 5, 2027, 1, LocalDateTime.of(2026, 12, 10, 0, 0));

        world.read(2027);
        world.read(2027);

        assertThat(preview.getOpeningBalance()).isEqualTo(3);
        assertThat(world.ledger.stream().filter(row -> row.getTransactionType() == TransactionType.CARRY_FORWARD)
                .map(LeaveTransaction::getDays)).containsExactly(5.0, -2.0);
    }

    // --- fixture -----------------------------------------------------------------------------

    @Test
    void casualLeaveResetsOnDecemberFirstAndPostsDecemberInItsCalendarMonth() {
        LeavePolicy casual = policy(1.0, 12.0);
        casual.setLeaveYearStartMonth(12);
        casual.setCarryForwardLimit(0.0);
        World world = new World(casual, LocalDate.of(2026, 11, 30));
        assertThat(world.read(2026).getAvailableBalance()).isEqualTo(12.0);
        assertThat(world.read(2027).getAvailableBalance()).isZero();
        world.today(LocalDate.of(2026, 12, 1));
        assertThat(world.read(2027).getAvailableBalance()).isEqualTo(1.0);
        world.today(LocalDate.of(2027, 1, 1));
        assertThat(world.read(2027).getAvailableBalance()).isEqualTo(2.0);
        assertThat(world.read(2027).getLastCalculationMonth()).isEqualTo(2);
        assertThat(world.ledger).filteredOn(row -> row.getReferenceYear() == 2026
                && row.getReferenceMonth() == 12).hasSize(1);
    }

    @Test
    void unpaidQuotaRenewsOncePerCycleWithoutCarryingThePreviousAllocation() {
        LeavePolicy unpaid = policy(null, 30.0);
        unpaid.setLeaveYearStartMonth(12);
        unpaid.setIsPaid(false);
        unpaid.setCarryForwardLimit(0.0);
        unpaid.setAccrualMethod(org.tornotron.echno_backend.leave.enums.AccrualMethod.IN_FULL_ON_QUALIFYING);
        World world = new World(unpaid, LocalDate.of(2026, 11, 30));
        assertThat(world.read(2026).getAvailableBalance()).isEqualTo(30.0);
        assertThat(world.read(2027).getAvailableBalance()).isZero();
        world.today(LocalDate.of(2026, 12, 1));
        assertThat(world.read(2027).getAvailableBalance()).isEqualTo(30.0);
        world.today(LocalDate.of(2027, 1, 1));
        assertThat(world.forceRecalculation(2027).getAvailableBalance()).isEqualTo(30.0);
        assertThat(world.ledger).hasSize(2);
    }

    @Test
    void earnedLeaveRemainsOneUncappedBalanceAtRollover() {
        LeavePolicy earned = policy(1.0, 12.0);
        earned.setLeaveYearStartMonth(12);
        World world = new World(earned, LocalDate.of(2026, 11, 30));
        assertThat(world.read(2026).getAvailableBalance()).isEqualTo(12.0);
        world.today(LocalDate.of(2026, 12, 1));
        assertThat(world.read(2027).getAvailableBalance()).isEqualTo(13.0);
        assertThat(world.read(2027).getCarryForwardExpiryDate()).isNull();
        world.today(LocalDate.of(2027, 12, 1));
        assertThat(world.read(2028).getAvailableBalance()).isEqualTo(25.0);
    }

    @Test
    void seededMaternityAndPaternityLeaveDoNotCarryIntoTheNextYear() {
        for (LeavePolicy seeded : LeavePolicyDefaultsSeeder.defaults()) {
            if (!List.of("ML", "PL").contains(seeded.getLeaveTypeCode())) {
                continue;
            }
            Organization organization = new Organization();
            organization.setId(ORG);
            seeded.setId(POLICY);
            seeded.setOrganization(organization);
            World world = new World(seeded, LocalDate.of(2026, 12, 20));
            world.employee.setGender("ML".equals(seeded.getLeaveTypeCode()) ? "Female" : "Male");
            double quota = seeded.getAnnualQuota();
            assertThat(world.read(2026).getAvailableBalance()).isEqualTo(quota);
            world.today(LocalDate.of(2027, 1, 2));
            LeaveBalance next = world.read(2027);
            assertThat(next.getCarryForwardFromPrevious()).as(seeded.getLeaveTypeCode()).isZero();
            assertThat(next.getAvailableBalance()).as(seeded.getLeaveTypeCode()).isEqualTo(quota);
        }
    }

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
        private LocalDate advanceAfterRead;

        MovableClock(LocalDate today) {
            set(today);
        }

        void set(LocalDate today) {
            instant = LocalDateTime.of(today, LocalTime.NOON).toInstant(ZoneOffset.UTC);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() {
            Instant result = instant;
            if (advanceAfterRead != null) {
                set(advanceAfterRead);
                advanceAfterRead = null;
            }
            return result;
        }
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
        private Runnable onAttendanceRead = () -> {};
        private double pending;
        private long nextId = 1;

        World(LeavePolicy policy, LocalDate today) {
            this(policy, today, false);
        }

        World(LeavePolicy policy, LocalDate today, boolean repair) {
            this(policy, today, repair, false);
        }

        World(LeavePolicy policy, LocalDate today, boolean repair, boolean reconcile) {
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

            when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(eq(EMPLOYEE), eq(POLICY), anyInt()))
                    .thenAnswer(call -> Optional.ofNullable(balances.get(call.<Integer>getArgument(2))));
            when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(eq(EMPLOYEE), eq(POLICY), anyInt()))
                    .thenAnswer(call -> Optional.ofNullable(balances.get(call.<Integer>getArgument(2))));
            when(balanceRepository.findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
                    eq(EMPLOYEE), eq(POLICY), anyInt())).thenAnswer(call -> balances.values().stream()
                            .filter(row -> row.getYear() < call.<Integer>getArgument(2))
                            .max(java.util.Comparator.comparing(LeaveBalance::getYear)));
            when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYearGreaterThanOrderByYearDesc(
                    eq(EMPLOYEE), eq(POLICY), anyInt())).thenAnswer(call -> balances.values().stream()
                            .filter(row -> row.getYear() > call.<Integer>getArgument(2))
                            .sorted(java.util.Comparator.comparing(LeaveBalance::getYear).reversed()).toList());
            when(balanceRepository.insertIfAbsent(eq(EMPLOYEE), eq(POLICY), eq(ORG), anyInt()))
                    .thenAnswer(call -> {
                        existingRow(call.getArgument(3), 0.0, 0.0, 0.0);
                        return 1;
                    });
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
            when(transactionRepository.findByLeaveBalanceIdOrderByCreatedAtDesc(anyLong())).thenAnswer(call ->
                    ledger.stream().filter(row -> row.getLeaveBalance().getId().equals(call.getArgument(0))).toList());
            when(transactionRepository.sumAdjustmentCredits(anyLong())).thenReturn(0.0);
            when(transactionRepository.sumAdjustmentDebits(anyLong())).thenReturn(0.0);

            when(requestRepository.sumApprovedDaysByEmployeePolicyYear(eq(EMPLOYEE), eq(POLICY), anyInt()))
                    .thenAnswer(call -> approved.stream()
                            .filter(a -> LeaveYear.endingYear(policy, a.start()) == call.<Integer>getArgument(2))
                            .mapToDouble(Approved::days).sum());
            when(requestRepository.sumPendingDaysByEmployeePolicyYear(anyLong(), anyLong(), anyInt()))
                    .thenAnswer(call -> pending);

            when(attendanceRepository.findByEmployeeIdAndAttendanceDateBetween(eq(EMPLOYEE), any(), any()))
                    .thenAnswer(call -> {
                        onAttendanceRead.run();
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
            org.springframework.test.util.ReflectionTestUtils.setField(accrualService, "repairCurrentYear", repair);
            balanceService = new LeaveBalanceService(balanceRepository, policyRepository, transactionRepository,
                    employeeRepository, mock(LeaveTransactionMapper.class), mock(LeaveBalanceMapper.class),
                    accrualService,
                    new LeaveCarryService(balanceRepository, transactionRepository, requestRepository,
                            reconcile, LocalDate.of(2020, 1, 1), clock),
                    new TransactionRetryTemplate(new TransactionalWorkRunner(), new SimpleMeterRegistry(), 1, 0, 0));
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

        void adjust(double days) {
            var dto = new org.tornotron.echno_backend.leave.dto.LeaveBalanceAdjustmentDto();
            dto.setEmployeeId(EMPLOYEE);
            dto.setLeavePolicyId(POLICY);
            dto.setDays(days);
            dto.setReason("Correction");
            balanceService.adjustBalance(dto);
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

        List<LeaveTransaction> accrualRows(int year, int month) {
            LeaveBalance balance = balances.get(year);
            return balance == null ? List.of() : rowsFor(balance.getId(), TransactionType.ACCRUAL, month, year);
        }

        double accrualSum(int year, int month) {
            return LeaveDays.round(accrualRows(year, month).stream().mapToDouble(LeaveTransaction::getDays).sum());
        }
    }
}
