package org.tornotron.echno_backend.people.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.AttendanceClock;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.leave.LeaveCalendarRepository;
import org.tornotron.echno_backend.leave.LeaveRequestRepository;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ChecksAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.people.PeopleDashboardAccess;
import org.tornotron.echno_backend.people.dto.AttendanceDay;
import org.tornotron.echno_backend.people.dto.AttendanceSection;
import org.tornotron.echno_backend.people.dto.DashboardScope;
import org.tornotron.echno_backend.people.dto.HeadcountSection;
import org.tornotron.echno_backend.people.dto.OnSiteSection;
import org.tornotron.echno_backend.people.dto.PeopleDashboardDto;
import org.tornotron.echno_backend.people.dto.PendingApprovalsSection;
import org.tornotron.echno_backend.people.dto.SectionAccess;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The People dashboard: headcount, on site, attendance and the caller's pending leave approvals.
 *
 * <p>Definitions, as agreed for the dashboard:
 * <ul>
 *   <li><b>Headcount</b>: employees in the active, probation or onLeave status who had joined by the
 *       date. Labour is not counted.
 *   <li><b>Present</b>: has a morning clock-in on the date, whatever the record's status, since a
 *       record stays PENDING_REGULARIZATION all day. Each person counts once across projects.
 *   <li><b>On site</b>: present, with a clock-in inside the project geofence or on a project with
 *       none, and, for today, no evening clock-out on that row yet.
 *   <li><b>Expected</b>: headcount minus people on full-day approved leave who did not clock in
 *       anyway. Half-day leave stays expected. So present never exceeds expected. Expected is wider
 *       than what the auto-absent sweep marks: someone on half-day leave, or on no open project, is
 *       expected here and is never marked absent automatically (see
 *       {@link org.tornotron.echno_backend.attendance.service.AttendanceDayMarker}), so expected
 *       minus present can exceed the day's ABSENT rows.
 *   <li><b>Attendance %</b>: present over expected, null on a non-working day.
 *   <li><b>vs last week</b>: the same weekday seven days earlier, in percentage points.
 * </ul>
 *
 * <p>Everything is computed live from today's employee list, attendance and leave_calendar: there
 * is no snapshot table, so a past day's expected count drifts a little as people join and leave.
 *
 * <p>Who sees what follows the {@code people-dashboard:read} grant. Held across the organization,
 * every section covers everyone. Held for assigned projects (the project manager), headcount is
 * denied, and on site and attendance cover the employees on those projects and the clock-ins at
 * them. Without it, only the caller's own pending approvals show.
 */
@Service
@ChecksAccess(PeopleDashboardAccess.AREA + ":" + AccessPermission.READ)
public class PeopleDashboardService {

    /** The statuses headcount counts: those that act for the organization. */
    static final Set<EmployeeStatus> HEADCOUNT_STATUSES =
            Set.of(EmployeeStatus.active, EmployeeStatus.probation, EmployeeStatus.onLeave);

    /** Working days in the trend, the date included. */
    static final int TREND_DAYS = 5;

    /** How far back the trend looks for its working days before giving up with fewer. */
    private static final int TREND_LOOKBACK_DAYS = 31;

    private final EmployeeRepository employeeRepository;
    private final AttendanceRepository attendanceRepository;
    private final LeaveCalendarRepository leaveCalendarRepository;
    private final LeaveRequestRepository leaveRequestRepository;
    private final WorkingCalendarService workingCalendarService;
    private final CurrentEmployeeService currentEmployeeService;
    private final CallerAccess access;
    private final AttendanceClock attendanceClock;

    public PeopleDashboardService(EmployeeRepository employeeRepository,
                                  AttendanceRepository attendanceRepository,
                                  LeaveCalendarRepository leaveCalendarRepository,
                                  LeaveRequestRepository leaveRequestRepository,
                                  WorkingCalendarService workingCalendarService,
                                  CurrentEmployeeService currentEmployeeService,
                                  CallerAccess access,
                                  AttendanceClock attendanceClock) {
        this.employeeRepository = employeeRepository;
        this.attendanceRepository = attendanceRepository;
        this.leaveCalendarRepository = leaveCalendarRepository;
        this.leaveRequestRepository = leaveRequestRepository;
        this.workingCalendarService = workingCalendarService;
        this.currentEmployeeService = currentEmployeeService;
        this.access = access;
        this.attendanceClock = attendanceClock;
    }

    /**
     * The dashboard for a date.
     *
     * @param requested the date, or null for today in the attendance zone
     * @throws InvalidRequestException if the date is in the future
     */
    @Transactional(readOnly = true)
    public PeopleDashboardDto dashboard(LocalDate requested) {
        LocalDate today = attendanceClock.today();
        LocalDate date = requested != null ? requested : today;
        if (date.isAfter(today)) {
            throw new InvalidRequestException("The dashboard date " + date + " is in the future; today is " + today);
        }

        Long orgId = TenantContext.getCurrentOrgId();
        Set<LocalDate> nonWorking = workingCalendarService.nonWorkingDays(date.minusDays(TREND_LOOKBACK_DAYS), date);
        boolean workingDay = !nonWorking.contains(date);
        PendingApprovalsSection pending = pendingApprovals();

        ProjectReach reach = access.projectsReached(PeopleDashboardAccess.AREA, AccessPermission.READ);
        if (reach.isEmpty()) {
            return new PeopleDashboardDto(date, workingDay, DashboardScope.NONE, HeadcountSection.denied(),
                    OnSiteSection.denied(), AttendanceSection.denied(), pending);
        }

        List<HeadcountMember> members = reach.everything()
                ? employeeRepository.findHeadcountMembers(orgId, HEADCOUNT_STATUSES)
                : employeeRepository.findHeadcountMembersOnProjects(orgId, reach.projectIds(), HEADCOUNT_STATUSES);

        List<LocalDate> trendDays = trendDays(date, nonWorking);
        LocalDate lastWeekDate = date.minusDays(7);
        Set<LocalDate> dates = new LinkedHashSet<>(trendDays);
        dates.add(date);
        dates.add(lastWeekDate);

        Map<LocalDate, List<ClockInFact>> clockIns = attendanceRepository
                .findClockInFacts(orgId, dates, ClockEventType.MORNING_CLOCK_IN, ClockEventType.EVENING_CLOCK_OUT)
                .stream()
                .filter(fact -> reach.admits(fact.projectId()))
                .collect(Collectors.groupingBy(ClockInFact::date));
        Map<LocalDate, List<LeaveDayFact>> leaveDays = leaveCalendarRepository.findLeaveDayFacts(orgId, dates)
                .stream()
                .collect(Collectors.groupingBy(LeaveDayFact::date));

        Figures figures = new Figures(members, clockIns, leaveDays, nonWorking);

        HeadcountSection headcount = reach.everything() ? headcount(figures, date) : HeadcountSection.denied();
        OnSiteSection onSite = onSite(figures, date, date.equals(today));
        AttendanceDay todayFigures = figures.day(date);
        AttendanceDay lastWeek = figures.day(lastWeekDate);
        Double vsLastWeek = todayFigures.percent() == null || lastWeek.percent() == null
                ? null
                : round1(todayFigures.percent() - lastWeek.percent());
        List<AttendanceDay> trend = trendDays.stream().map(figures::day).toList();
        AttendanceSection attendance = new AttendanceSection(SectionAccess.GRANTED, todayFigures, lastWeek, vsLastWeek, trend);

        DashboardScope scope = reach.everything() ? DashboardScope.ORGANIZATION : DashboardScope.ASSIGNED_PROJECTS;
        return new PeopleDashboardDto(date, workingDay, scope, headcount, onSite, attendance, pending);
    }

    private PendingApprovalsSection pendingApprovals() {
        long count = currentEmployeeService.currentEmployee()
                .map(Employee::getId)
                .map(id -> leaveRequestRepository.countByCurrentApproverIdAndStatus(id, LeaveStatus.PENDING_APPROVAL))
                .orElse(0L);
        return new PendingApprovalsSection(SectionAccess.GRANTED, count);
    }

    private static HeadcountSection headcount(Figures figures, LocalDate date) {
        Set<Long> base = figures.membersOn(date);
        Map<EmployeeStatus, Integer> byStatus = new HashMap<>();
        for (HeadcountMember member : figures.members) {
            if (base.contains(member.employeeId())) {
                byStatus.merge(member.status(), 1, Integer::sum);
            }
        }
        Set<Long> onLeave = new HashSet<>();
        Set<Long> fullDay = new HashSet<>();
        for (LeaveDayFact leave : figures.leaveOn(date)) {
            if (base.contains(leave.employeeId())) {
                onLeave.add(leave.employeeId());
                if (leave.fullDay()) {
                    fullDay.add(leave.employeeId());
                }
            }
        }
        // Somebody with a full day and a half day on one date (two requests) is on leave all day.
        int halfDay = (int) onLeave.stream().filter(id -> !fullDay.contains(id)).count();
        return new HeadcountSection(SectionAccess.GRANTED, base.size(),
                byStatus.getOrDefault(EmployeeStatus.active, 0),
                byStatus.getOrDefault(EmployeeStatus.probation, 0),
                byStatus.getOrDefault(EmployeeStatus.onLeave, 0),
                onLeave.size(), halfDay);
    }

    private static OnSiteSection onSite(Figures figures, LocalDate date, boolean isToday) {
        Set<Long> base = figures.membersOn(date);
        Set<Long> present = new HashSet<>();
        Set<Long> clockedInOnSite = new HashSet<>();
        Set<Long> onSite = new HashSet<>();
        for (ClockInFact fact : figures.clockInsOn(date)) {
            if (!base.contains(fact.employeeId())) {
                continue;
            }
            present.add(fact.employeeId());
            if (fact.onSite()) {
                clockedInOnSite.add(fact.employeeId());
                if (!isToday || !Boolean.TRUE.equals(fact.clockedOut())) {
                    onSite.add(fact.employeeId());
                }
            }
        }
        int outside = (int) present.stream().filter(id -> !clockedInOnSite.contains(id)).count();
        return new OnSiteSection(SectionAccess.GRANTED, onSite.size(), present.size(), outside);
    }

    /** The last {@link #TREND_DAYS} working days up to and including the date, oldest first. */
    private static List<LocalDate> trendDays(LocalDate date, Set<LocalDate> nonWorking) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = date; days.size() < TREND_DAYS && !day.isBefore(date.minusDays(TREND_LOOKBACK_DAYS));
             day = day.minusDays(1)) {
            if (!nonWorking.contains(day)) {
                days.add(day);
            }
        }
        Collections.reverse(days);
        return days;
    }

    private static Double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /** The facts read for one dashboard, and the day figures worked out from them. */
    private static final class Figures {

        private final List<HeadcountMember> members;
        private final Map<LocalDate, List<ClockInFact>> clockIns;
        private final Map<LocalDate, List<LeaveDayFact>> leaveDays;
        private final Set<LocalDate> nonWorking;

        Figures(List<HeadcountMember> members, Map<LocalDate, List<ClockInFact>> clockIns,
                Map<LocalDate, List<LeaveDayFact>> leaveDays, Set<LocalDate> nonWorking) {
            this.members = members;
            this.clockIns = clockIns;
            this.leaveDays = leaveDays;
            this.nonWorking = nonWorking;
        }

        /** The members who had joined by the date. */
        Set<Long> membersOn(LocalDate date) {
            Set<Long> ids = new HashSet<>();
            for (HeadcountMember member : members) {
                if (member.joiningDate() == null || !member.joiningDate().toLocalDate().isAfter(date)) {
                    ids.add(member.employeeId());
                }
            }
            return ids;
        }

        List<ClockInFact> clockInsOn(LocalDate date) {
            return clockIns.getOrDefault(date, List.of());
        }

        List<LeaveDayFact> leaveOn(LocalDate date) {
            return leaveDays.getOrDefault(date, List.of());
        }

        AttendanceDay day(LocalDate date) {
            Set<Long> base = membersOn(date);
            Set<Long> present = new HashSet<>();
            for (ClockInFact fact : clockInsOn(date)) {
                if (base.contains(fact.employeeId())) {
                    present.add(fact.employeeId());
                }
            }
            Set<Long> awayAllDay = new HashSet<>();
            for (LeaveDayFact leave : leaveOn(date)) {
                if (leave.fullDay() && base.contains(leave.employeeId()) && !present.contains(leave.employeeId())) {
                    awayAllDay.add(leave.employeeId());
                }
            }
            int expected = base.size() - awayAllDay.size();
            // nonWorking only reaches back as far as the trend looks; last week's date always sits inside it.
            boolean working = !nonWorking.contains(date);
            Double percent = working && expected > 0 ? round1(100.0 * present.size() / expected) : null;
            return new AttendanceDay(date, percent, present.size(), expected);
        }
    }
}
