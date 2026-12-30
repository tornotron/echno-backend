package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.organization.Organization;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the decisions {@link LeaveCarryService} makes around its queries: when it does
 * nothing at all, and what a booking after the expiry date may still use.
 *
 * <p>The repositories are Mockito mocks answering fixed figures, so nothing here runs a query or
 * says anything about what the queries return; {@code LeaveCarryForwardIT} and
 * {@code LeaveBalanceConcurrencyIT} run them against CockroachDB and drive the reconciliation end
 * to end.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveCarryServiceTest {

    private static final int YEAR = 2026;
    private static final LocalDate EXPIRY = LocalDate.of(YEAR, 4, 1);

    @Mock private LeaveBalanceRepository balanceRepository;
    @Mock private LeaveTransactionRepository transactionRepository;
    @Mock private LeaveRequestRepository requestRepository;

    private LeaveBalance balance;

    @Test
    void enabledReconciliationRequiresAnExplicitCutoff() {
        for (String missing : new String[] {null, "", "   "}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> new LeaveCarryService(
                    balanceRepository, transactionRepository, requestRepository, true, missing))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("expiry-effective-from");
        }
        assertThat(new LeaveCarryService(balanceRepository, transactionRepository, requestRepository,
                false, "").isEnabled()).isFalse();
        assertThat(new LeaveCarryService(balanceRepository, transactionRepository, requestRepository,
                true, "2026-04-01").isEnabled()).isTrue();
    }

    @BeforeEach
    void setUp() {
        Organization organization = new Organization();
        organization.setId(1L);

        Employee employee = new Employee();
        employee.setId(7L);
        employee.setOrganization(organization);
        employee.setJoiningDate(LocalDateTime.of(YEAR - 3, 1, 10, 9, 0));

        LeavePolicy policy = new LeavePolicy();
        policy.setId(3L);
        policy.setCarryForwardLimit(5.0);
        policy.setCarryForwardExpiryMonths(3);

        balance = new LeaveBalance();
        balance.setId(11L);
        balance.setEmployee(employee);
        balance.setLeavePolicy(policy);
        balance.setYear(YEAR);
        balance.setOpeningBalance(3.0);
        balance.setCarryForwardFromPrevious(3.0);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
    }

    private LeaveCarryService service(boolean enabled, LocalDate cutOff, int month, int day) {
        Clock clock = Clock.fixed(LocalDate.of(YEAR, month, day).atStartOfDay(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault());
        return new LeaveCarryService(balanceRepository, transactionRepository, requestRepository,
                enabled, cutOff, clock);
    }

    private static LeaveBalanceDto read(double bookable, double carried, LocalDate expiry) {
        LeaveBalanceDto dto = LeaveBalanceDto.builder()
                .year(YEAR)
                .bookable(bookable)
                .carryForwardFromPrevious(carried)
                .openingBalance(carried)
                .carryForwardExpiryDate(expiry)
                .build();
        return dto;
    }

    @Test
    void switchedOffItTouchesNothing() {
        LeaveCarryService service = service(false, null, 4, 10);

        service.reconcile(balance);

        assertThat(service.appliesTo(balance.getLeavePolicy(), YEAR)).isFalse();
        verifyNoInteractions(balanceRepository, transactionRepository, requestRepository);
        assertThat(balance.getOpeningBalance()).isEqualTo(3.0);
    }

    @Test
    void theShippedDisabledInstanceNeverApplies() {
        assertThat(LeaveCarryService.disabled().appliesTo(balance.getLeavePolicy(), YEAR)).isFalse();
        assertThat(LeaveCarryService.disabled().isEnabled()).isFalse();
    }

    @Test
    void aClosedYearIsNeverReconciledByARead() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 4, 10);
        balance.setYear(YEAR - 1);

        service.reconcile(balance);

        assertThat(service.appliesTo(balance.getLeavePolicy(), YEAR - 1)).isFalse();
        verifyNoInteractions(balanceRepository, transactionRepository, requestRepository);
    }

    @Test
    void withoutALastYearRowTheRecordedCarryStands() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(anyLong(), anyLong(), anyInt()))
                .thenReturn(Optional.empty());
        when(transactionRepository.sumDaysByBalanceAndType(anyLong(), any())).thenReturn(0.0);

        service.reconcile(balance);

        assertThat(balance.getCarryForwardFromPrevious()).isEqualTo(3.0);
        assertThat(balance.getOpeningBalance()).isEqualTo(3.0);
        assertThat(balance.getCarryForwardExpiryDate()).isEqualTo(EXPIRY);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void legacyLimitIsFlooredButPendingAndFractionalCreditStayExact() {
        LeaveCarryService carry = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);
        balance.getLeavePolicy().setCarryForwardLimit(7.3);
        LeaveBalance prior = new LeaveBalance();
        prior.setId(10L);
        prior.setEmployee(balance.getEmployee());
        prior.setLeavePolicy(balance.getLeavePolicy());
        prior.setYear(YEAR - 1);
        prior.setAccrued(8.25);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(7L, 3L, YEAR - 1))
                .thenReturn(Optional.of(prior));
        when(requestRepository.sumPendingDaysByEmployeePolicyYear(7L, 3L, YEAR - 1))
                .thenReturn(1.5, 0.0);
        carry.reconcile(balance);
        assertThat(balance.getOpeningBalance()).isEqualTo(6.75);
        carry.reconcile(balance);
        assertThat(balance.getOpeningBalance()).isEqualTo(7.0);
    }

    private LeaveBalance priorCredit(int year, double accrued, double carry) {
        LeaveBalance prior = new LeaveBalance();
        prior.setId(10L);
        prior.setEmployee(balance.getEmployee());
        prior.setLeavePolicy(balance.getLeavePolicy());
        prior.setYear(year);
        prior.setAccrued(accrued);
        prior.setCarryForwardFromPrevious(carry);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(7L, 3L, year))
                .thenReturn(Optional.of(prior));
        return prior;
    }

    @Test
    void futureBookingAcrossGapStillReservesCredit() {
        balance.getLeavePolicy().setCarryForwardLimit(null);
        balance.getLeavePolicy().setCarryForwardExpiryMonths(null);
        LeaveBalance prior = priorCredit(YEAR - 2, 5, 0);
        when(balanceRepository.findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
                7L, 3L, YEAR)).thenReturn(Optional.of(prior));
        balance.setPending(5.0);
        var carry = service(true, EXPIRY, 1, 1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> carry.checkSuccessors(List.of(balance),
                YEAR - 2, 1, EXPIRY.minusYears(2), EXPIRY.minusYears(2).atStartOfDay(), accrual))
                .hasMessageContaining("following cycle");
    }

    @Mock private LeaveAccrualService accrual;

    @Test
    void pendingMarchLeaveUsesCarryEvenWhenCheckedInApril() {
        priorCredit(YEAR - 1, 6, 0);
        when(requestRepository.sumPendingDaysByEmployeePolicyYear(7L, 3L, YEAR - 1)).thenReturn(1.0);
        balance.setPending(5.0);
        when(requestRepository.sumDaysStartingBefore(eq(7L), eq(3L), eq(YEAR), eq(EXPIRY), any(), any()))
                .thenReturn(5.0);
        service(true, EXPIRY, 4, 2).checkSuccessors(List.of(balance), YEAR - 1, 0,
                EXPIRY.minusMonths(4), EXPIRY.plusDays(1).atStartOfDay(), accrual);
    }

    @Test
    void backdatedMarchChargeRestoresCreditBeforeProjectingCarry() {
        priorCredit(YEAR - 1, 3, 5);
        balance.setUsed(3.0);
        LocalDate expiry = EXPIRY.minusYears(1);
        service(true, expiry, 4, 2).checkSuccessors(List.of(balance), YEAR - 1, 5,
                expiry.minusDays(5), expiry.plusDays(1).atStartOfDay(), accrual);
    }

    @Test
    void staleSuccessorIsRefreshedBeforeCheckingCapacity() {
        priorCredit(YEAR - 1, 4, 0);
        balance.setUsed(4.0);
        LocalDate today = LocalDate.of(YEAR, 1, 2);
        when(accrual.needsSettlement(balance, today)).thenReturn(true);
        org.mockito.Mockito.doAnswer(call -> {
            balance.setAccrued(2.0);
            return null;
        }).when(accrual).recalculate(balance, today.atStartOfDay());
        service(true, EXPIRY, 1, 2).checkSuccessors(List.of(balance), YEAR - 1, 1,
                today.minusDays(4), today.atStartOfDay(), accrual);
        assertThat(balance.getAccrued()).isEqualTo(2);
    }

    @Test
    void lateApprovalRestoresHistoricalExpiryOnlyOnce() {
        balance.setOpeningBalance(0.0);
        when(transactionRepository.sumDaysByBalanceAndType(11L, TransactionType.EXPIRY))
                .thenReturn(-3.0, 0.0);
        when(requestRepository.sumDaysStartingBefore(eq(7L), eq(3L), eq(YEAR), eq(EXPIRY), any(), any()))
                .thenReturn(3.0);
        var carry = service(true, EXPIRY, 4, 2);
        carry.afterApproval(balance, EXPIRY.plusYears(1));
        carry.afterApproval(balance, EXPIRY.plusYears(1));
        assertThat(balance.getOpeningBalance()).isEqualTo(3.0);
        verify(transactionRepository).save(org.mockito.ArgumentMatchers.<LeaveTransaction>argThat(
                row -> row.getTransactionType() == TransactionType.EXPIRY && row.getDays() == 3.0));
    }

    @Test
    void backdatedSubmissionCannotSpendCreditUsedInTheNextCycle() {
        LeaveCarryService carry = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);
        LeaveBalance prior = new LeaveBalance();
        prior.setId(10L);
        prior.setEmployee(balance.getEmployee());
        prior.setLeavePolicy(balance.getLeavePolicy());
        prior.setYear(YEAR - 1);
        prior.setAccrued(5.0);
        balance.setOpeningBalance(5.0);
        balance.setUsed(5.0);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(7L, 3L, YEAR - 1))
                .thenReturn(Optional.of(prior));
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                carry.checkSuccessors(List.of(balance), YEAR - 1, 5,
                        LocalDate.of(YEAR - 1, 12, 31), LocalDate.of(YEAR, 1, 2).atStartOfDay(), accrual))
                .hasMessageContaining("following cycle");
        assertThat(balance.getBookableBalance()).isZero();
    }

    @Test
    void theLastYearRowIsReadButNeverSaved() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);
        LeaveBalance previous = new LeaveBalance();
        previous.setId(10L);
        previous.setEmployee(balance.getEmployee());
        previous.setLeavePolicy(balance.getLeavePolicy());
        previous.setYear(YEAR - 1);
        previous.setCarryForwardFromPrevious(0.0);
        previous.setAccrued(10.0);
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(7L, 3L, YEAR - 1))
                .thenReturn(Optional.of(previous));
        when(requestRepository.sumApprovedDaysByEmployeePolicyYear(7L, 3L, YEAR - 1)).thenReturn(2.0);
        when(transactionRepository.sumAdjustmentDebits(10L)).thenReturn(0.0);
        when(transactionRepository.sumDaysByBalanceAndType(anyLong(), any())).thenReturn(0.0);

        service.reconcile(balance);

        assertThat(balance.getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(balance.getOpeningBalance()).isEqualTo(5.0);
        verify(balanceRepository).save(balance);
        verify(balanceRepository, never()).save(previous);
    }

    @Test
    void aBookingAfterTheExpiryCannotUseCarryThatWillHaveExpired() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);
        when(requestRepository.sumDaysStartingBefore(eq(7L), eq(3L), eq(YEAR), eq(EXPIRY), any(), eq(99L)))
                .thenReturn(1.0);

        double bookable = service.bookableFrom(read(10.0, 5.0, EXPIRY), 7L, 3L, LocalDate.of(YEAR, 5, 4), 99L);

        // Five carried, one committed before 1 April: four will expire unused.
        assertThat(bookable).isEqualTo(6.0);
    }

    @Test
    void aBookingBeforeTheExpiryMayUseTheCarry() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 2, 10);

        double bookable = service.bookableFrom(read(10.0, 5.0, EXPIRY), 7L, 3L, LocalDate.of(YEAR, 3, 31), null);

        assertThat(bookable).isEqualTo(10.0);
        verifyNoInteractions(requestRepository);
    }

    @Test
    void onceTheExpiryHasPassedTheStoredFigureAlreadyCarriesIt() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 4, 1);

        LeaveBalanceDto snapshot = read(10.0, 5.0, EXPIRY).toBuilder()
                .openingBalance(0.0)
                .build();
        double bookable = service.bookableFrom(snapshot, 7L, 3L, LocalDate.of(YEAR, 5, 4), null);

        assertThat(bookable).isEqualTo(10.0);
    }

    @Test
    void aGrandfatheredExpiryDoesNotLimitBookings() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 6, 1), 2, 10);

        LeaveBalanceDto snapshot = read(10.0, 5.0, EXPIRY).toBuilder()
                .openingBalance(0.0)
                .build();
        double bookable = service.bookableFrom(snapshot, 7L, 3L, LocalDate.of(YEAR, 5, 4), null);

        assertThat(bookable).isEqualTo(10.0);
    }

    @Test
    void switchedOffABookingSeesTheStoredFigure() {
        LeaveCarryService service = service(false, null, 2, 10);

        LeaveBalanceDto snapshot = read(10.0, 5.0, EXPIRY).toBuilder()
                .openingBalance(0.0)
                .build();
        double bookable = service.bookableFrom(snapshot, 7L, 3L, LocalDate.of(YEAR, 5, 4), null);

        assertThat(bookable).isEqualTo(10.0);
    }

    @Test
    void theExpiryDateIsTheFirstUnavailableDay() {
        LeavePolicy policy = balance.getLeavePolicy();

        assertThat(LeaveCarryService.expiryDate(policy, YEAR, 5.0)).isEqualTo(EXPIRY);
        assertThat(LeaveCarryService.expiryDate(policy, YEAR, 0.0)).isNull();
        policy.setCarryForwardExpiryMonths(null);
        assertThat(LeaveCarryService.expiryDate(policy, YEAR, 5.0)).isNull();
    }

    @Test
    void continuousLeaveIgnoresLegacyExpiryAndKeepsAllAvailableDays() {
        LeavePolicy policy = balance.getLeavePolicy();
        policy.setCarryForwardLimit(null);
        policy.setCarryForwardExpiryMonths(null);
        LeaveBalance previous = new LeaveBalance();
        previous.setId(10L);
        previous.setEmployee(balance.getEmployee());
        previous.setLeavePolicy(policy);
        previous.setYear(YEAR - 1);
        previous.setAccrued(10.0);
        previous.setCarryForwardFromPrevious(7.0);
        previous.setCarryForwardExpiryDate(EXPIRY.minusYears(1));
        when(balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(7L, 3L, YEAR - 1))
                .thenReturn(Optional.of(previous));
        when(requestRepository.sumApprovedDaysByEmployeePolicyYear(7L, 3L, YEAR - 1)).thenReturn(2.0);
        service(true, EXPIRY.minusYears(2), 7, 1).reconcile(balance);
        assertThat(balance.getOpeningBalance()).isEqualTo(15.0);
        assertThat(balance.getCarryForwardExpiryDate()).isNull();
        verify(requestRepository, never()).sumDaysStartingBefore(any(), any(), any(), any(), any(), any());
    }

    @Test
    void zeroLimitRemovesStaleCreditEvenWithoutAPredecessor() {
        balance.getLeavePolicy().setCarryForwardLimit(0.0);
        service(true, EXPIRY, 7, 1).reconcile(balance);
        assertThat(balance.getOpeningBalance()).isZero();
        assertThat(balance.getCarryForwardFromPrevious()).isZero();
        assertThat(balance.getCarryForwardExpiryDate()).isNull();
        verifyNoInteractions(requestRepository);
    }

    @Test
    void decemberStartsTheNextCycleAndOnlyExplicitExpiryUsesAMonthOffset() {
        LeavePolicy policy = balance.getLeavePolicy();
        policy.setLeaveYearStartMonth(12);
        LeaveCarryService service = service(true, EXPIRY, 12, 1);
        assertThat(service.appliesTo(policy, YEAR)).isFalse();
        assertThat(service.appliesTo(policy, YEAR + 1)).isTrue();
        assertThat(LeaveCarryService.expiryDate(policy, YEAR + 1, 5)).isEqualTo(LocalDate.of(YEAR + 1, 3, 1));
    }

    @Test
    void aMissingCycleDoesNotEraseContinuousCreditOrInventAccrual() {
        LeavePolicy policy = balance.getLeavePolicy();
        policy.setCarryForwardLimit(null);
        policy.setCarryForwardExpiryMonths(null);
        LeaveBalance earlier = new LeaveBalance();
        earlier.setId(9L);
        earlier.setEmployee(balance.getEmployee());
        earlier.setLeavePolicy(policy);
        earlier.setYear(YEAR - 2);
        earlier.setAccrued(6.5);
        earlier.setCarryForwardFromPrevious(2.0);
        when(balanceRepository.findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
                7L, 3L, YEAR)).thenReturn(Optional.of(earlier));
        when(requestRepository.sumApprovedDaysByEmployeePolicyYear(7L, 3L, YEAR - 2)).thenReturn(1.0);
        service(true, EXPIRY, 6, 10).reconcile(balance);
        assertThat(balance.getOpeningBalance()).isEqualTo(7.5);
        verify(balanceRepository, never()).save(earlier);
    }

    @Test
    void afterMidnightTheSnapshotStillIncludesUnexpiredOpeningCredit() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 4, 1);
        LeaveBalanceDto snapshot = read(9, 5, EXPIRY);
        assertThat(service.bookableFrom(snapshot, 7L, 3L, EXPIRY, null)).isEqualTo(4);
    }

    @Test
    void backdatedBookingCanUseExpiredCreditWithoutCountingItTwice() {
        LeaveCarryService service = service(true, LocalDate.of(YEAR, 1, 1), 4, 2);
        LeaveBalanceDto snapshot = read(4, 5, EXPIRY).toBuilder()
                .openingBalance(0.0)
                .build();
        assertThat(service.bookableFrom(snapshot, 7L, 3L, EXPIRY.minusDays(5), null)).isEqualTo(9);
        assertThat(service.bookableFrom(snapshot, 7L, 3L, EXPIRY, null)).isEqualTo(4);
        snapshot = snapshot.toBuilder()
                .openingBalance(2.0)
                .build();
        assertThat(service.bookableFrom(snapshot, 7L, 3L, EXPIRY.minusDays(5), null)).isEqualTo(7);
    }
}
