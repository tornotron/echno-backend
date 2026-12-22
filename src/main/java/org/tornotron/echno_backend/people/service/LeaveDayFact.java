package org.tornotron.echno_backend.people.service;

import org.tornotron.echno_backend.leave.enums.HalfDayType;

import java.time.LocalDate;

/**
 * One approved leave day from leave_calendar. Read by a JPQL constructor expression.
 *
 * @param date       the day
 * @param employeeId whose leave it is
 * @param dayType    a full day or one half
 */
public record LeaveDayFact(LocalDate date, Long employeeId, HalfDayType dayType) {

    public boolean fullDay() {
        return dayType == null || dayType == HalfDayType.FULL_DAY;
    }
}
