package org.tornotron.echno_backend.leave;

import java.time.LocalDate;

/** Balance keys use the ending year. Ledger references always use actual calendar dates. */
record LeaveYear(LocalDate start) {
    static LeaveYear of(LeavePolicy policy, int endingYear) {
        int month = policy.getLeaveYearStartMonth();
        return new LeaveYear(LocalDate.of(month == 1 ? endingYear : endingYear - 1, month, 1));
    }

    static int endingYear(LeavePolicy policy, LocalDate date) {
        int month = policy.getLeaveYearStartMonth();
        return date.getYear() + (month > 1 && date.getMonthValue() >= month ? 1 : 0);
    }

    /** One-based month in this cycle, zero before it begins, twelve once closed. */
    int elapsed(LocalDate date) {
        if (date.isBefore(start)) {
            return 0;
        }
        if (!date.isBefore(start.plusYears(1))) {
            return 12;
        }
        return 1 + Math.floorMod(date.getMonthValue() - start.getMonthValue(), 12);
    }

    LocalDate month(int ordinal) {
        return start.plusMonths(ordinal - 1L);
    }
}
