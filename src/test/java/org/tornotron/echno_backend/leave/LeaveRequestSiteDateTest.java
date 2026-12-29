package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.leave.dto.LeaveRequestCreationDto;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Advance notice and the backdating limit count days from today at the sites. At 23:00 UTC on
 * 25 December it is already 26 December in India, so a leave starting on the 27th gives one
 * day of notice, which is short of a two-day rule (#1109). Counted from the JVM's UTC date it
 * looked like two days and was accepted.
 */
@ExtendWith(MockitoExtension.class)
class LeaveRequestSiteDateTest {

    private static final Clock LATE_EVENING_UTC =
            Clock.fixed(Instant.parse("2026-12-25T23:00:00Z"), ZoneId.of("Asia/Kolkata"));

    @Mock private LeaveRequestRepository requestRepository;
    @Mock private LeaveBalanceService balanceService;
    @Mock private WorkingCalendarService workingCalendarService;

    private LeaveRequestValidator validator;

    @BeforeEach
    void setUp() {
        validator = new LeaveRequestValidator(requestRepository, balanceService, workingCalendarService);
        validator.setSiteClock(LATE_EVENING_UTC);
    }

    private static LeavePolicy twoDaysNotice() {
        LeavePolicy policy = new LeavePolicy();
        policy.setLeaveTypeName("Casual Leave");
        policy.setAdvanceNoticeDays(2);
        return policy;
    }

    private static LeaveRequestCreationDto oneDay(LocalDate date) {
        LeaveRequestCreationDto dto = new LeaveRequestCreationDto(
                null,
                date,
                null,
                date,
                null,
                null,
                null,
                null,
                null,
                null);
        return dto;
    }

    @Test
    void noticeIsCountedFromTodayInIndia_whileUtcIsStillOnTheDayBefore() {
        assertThatThrownBy(() -> validator.validate(new Employee(), twoDaysNotice(),
                oneDay(LocalDate.of(2026, 12, 27)), null))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("requires at least 2 days advance notice, but only 1 days remain");
    }

    @Test
    void yesterdayInIndiaIsAPastDate_underAPolicyThatAsksForNotice() {
        assertThatThrownBy(() -> validator.validate(new Employee(), twoDaysNotice(),
                oneDay(LocalDate.of(2026, 12, 25)), null))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("cannot be requested for a past date");
    }
}
