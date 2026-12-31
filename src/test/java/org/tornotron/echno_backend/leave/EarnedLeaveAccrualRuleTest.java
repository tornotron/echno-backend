package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The two rules the Earned Leave accrual rests on: what counts as a day worked, and what a month credits. */
class EarnedLeaveAccrualRuleTest {

    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

    @Test
    void aPresentDayCountsOnceWhateverTheNumberOfProjects() {
        assertThat(EarnedLeaveAccrualService.daysWorked(List.of(
                row(MONDAY, AttendanceStatus.PRESENT, ApprovalStatus.PENDING),
                row(MONDAY, AttendanceStatus.HALF_DAY, ApprovalStatus.APPROVED)))).isEqualTo(1.0);
    }

    @Test
    void lateEarlyAndOvertimeAreFullDaysAndHalfDaysAreHalf() {
        assertThat(EarnedLeaveAccrualService.daysWorked(List.of(
                row(MONDAY, AttendanceStatus.LATE, ApprovalStatus.PENDING),
                row(MONDAY.plusDays(1), AttendanceStatus.EARLY_CHECKOUT, ApprovalStatus.PENDING),
                row(MONDAY.plusDays(2), AttendanceStatus.OVERTIME, ApprovalStatus.APPROVED),
                row(MONDAY.plusDays(3), AttendanceStatus.HALF_DAY, ApprovalStatus.PENDING)))).isEqualTo(3.5);
    }

    @Test
    void absenceLeaveOffDaysPendingRegularizationAndRejectedRowsCountNothing() {
        assertThat(EarnedLeaveAccrualService.daysWorked(List.of(
                row(MONDAY, AttendanceStatus.ABSENT, ApprovalStatus.PENDING),
                row(MONDAY.plusDays(1), AttendanceStatus.LEAVE, ApprovalStatus.APPROVED),
                row(MONDAY.plusDays(2), AttendanceStatus.WEEKLY_OFF, ApprovalStatus.APPROVED),
                row(MONDAY.plusDays(3), AttendanceStatus.HOLIDAY, ApprovalStatus.APPROVED),
                row(MONDAY.plusDays(4), AttendanceStatus.PENDING_REGULARIZATION, ApprovalStatus.PENDING),
                row(MONDAY.plusDays(5), AttendanceStatus.PRESENT, ApprovalStatus.REJECTED)))).isZero();
    }

    @Test
    void aPunchStillAwaitingGeofenceApprovalCountsNothingUntilApproved() {
        Attendance outside = row(MONDAY, AttendanceStatus.PRESENT, ApprovalStatus.PENDING);
        outside.setRequiresGeofenceApproval(true);
        Attendance approved = row(MONDAY.plusDays(1), AttendanceStatus.PRESENT, ApprovalStatus.APPROVED);
        approved.setRequiresGeofenceApproval(true);
        Attendance inside = row(MONDAY.plusDays(2), AttendanceStatus.PRESENT, ApprovalStatus.PENDING);

        assertThat(EarnedLeaveAccrualService.daysWorked(List.of(outside, approved, inside))).isEqualTo(2.0);
    }

    @Test
    void daysShortOfABlockCarryIntoTheNextMonth() {
        // 0.5 per 20: 19 days credit nothing, 19 more reach 38 and credit one block.
        assertThat(EarnedLeaveAccrualService.credit(19, 0, 0.5, 20)).isZero();
        assertThat(EarnedLeaveAccrualService.credit(38, 0, 0.5, 20)).isEqualTo(0.5);
        assertThat(EarnedLeaveAccrualService.credit(40, 0.5, 0.5, 20)).isEqualTo(0.5);
        assertThat(EarnedLeaveAccrualService.credit(61, 1.0, 0.5, 20)).isEqualTo(0.5);
    }

    @Test
    void loweringTheRateMidYearTakesNothingBack() {
        assertThat(EarnedLeaveAccrualService.credit(40, 2.0, 0.5, 20)).isZero();
    }

    private static Attendance row(LocalDate date, AttendanceStatus status, ApprovalStatus approval) {
        return Attendance.builder().attendanceDate(date).status(status).approvalStatus(approval).build();
    }
}
