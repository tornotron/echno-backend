package org.tornotron.echno_backend.attendance.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.holiday.WorkingCalendarService;
import org.tornotron.echno_backend.leave.LeaveCalendarRepository;
import org.tornotron.echno_backend.leave.LeaveRequest;
import org.tornotron.echno_backend.leave.enums.HalfDayType;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Writes the attendance days nobody clocked in for: the days of an approved leave, and the days an
 * employee was expected and did not turn up.
 *
 * <p>An attendance row belongs to one project, and an employee can be assigned to several. These
 * days go on one of them, the employee's home project: the one they last attended in person,
 * or failing that the lowest-id project they are assigned to. One row a day, so the monthly
 * summary, which counts rows, counts the day once. An employee on no open project has nowhere to
 * put the row and gets none.
 */
@Slf4j
@Service
public class AttendanceDayMarker {

    /** Projects whose work is over. Nobody is expected on them. */
    static final Set<ProjectCreationStatus> FINISHED_PROJECTS = EnumSet.of(
            ProjectCreationStatus.closed, ProjectCreationStatus.completed,
            ProjectCreationStatus.dropped, ProjectCreationStatus.cancelled);

    /** The employees expected at work. Someone on extended leave, or gone, is not. */
    static final Set<EmployeeStatus> EXPECTED_AT_WORK = EnumSet.of(EmployeeStatus.active, EmployeeStatus.probation);

    private final AttendanceRepository attendanceRepository;
    private final ProjectRepository projectRepository;
    private final AttendanceSettingsService settingsService;
    private final WorkingCalendarService workingCalendar;
    private final LeaveCalendarRepository leaveCalendarRepository;

    public AttendanceDayMarker(AttendanceRepository attendanceRepository,
                               ProjectRepository projectRepository,
                               AttendanceSettingsService settingsService,
                               WorkingCalendarService workingCalendar,
                               LeaveCalendarRepository leaveCalendarRepository) {
        this.attendanceRepository = attendanceRepository;
        this.projectRepository = projectRepository;
        this.settingsService = settingsService;
        this.workingCalendar = workingCalendar;
        this.leaveCalendarRepository = leaveCalendarRepository;
    }

    /**
     * Records an approved leave's whole working days as LEAVE.
     *
     * <p>Weekly offs and holidays are skipped, and so are half days: the employee works the other
     * half and clocks in for it as usual, and the leave calendar still shows the half. A day they
     * already clocked in for is left as it is. A day with an untouched row (an absence, say,
     * marked before a leave for it was approved) becomes the leave day.
     *
     * <p>Safe to call again for the same request: its own LEAVE rows are found and kept.
     */
    @Transactional
    public void recordLeave(LeaveRequest request) {
        Long orgId = request.getOrganization().getId();
        Long employeeId = request.getEmployee().getId();
        LocalDate start = request.getStartDate();
        LocalDate end = request.getEndDate();

        Set<LocalDate> nonWorking = workingCalendar.nonWorkingDays(start, end);
        Map<LocalDate, List<Attendance>> rowsByDate = attendanceRepository
                .findByEmployeeIdAndAttendanceDateBetween(employeeId, start, end).stream()
                .collect(Collectors.groupingBy(Attendance::getAttendanceDate));

        Map<Long, Project> assigned = projectRepository.findByEmployees_IdAndOrganization_Id(employeeId, orgId)
                .stream()
                .filter(project -> project.getStatus() == null || !FINISHED_PROJECTS.contains(project.getStatus()))
                .collect(Collectors.toMap(Project::getId, project -> project, (a, b) -> a, LinkedHashMap::new));
        Project home = null;
        boolean homeResolved = false;

        String leaveType = request.getLeavePolicy() != null ? request.getLeavePolicy().getLeaveTypeCode() : null;

        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (nonWorking.contains(date) || isHalfDay(request, date)) {
                continue;
            }
            List<Attendance> rows = rowsByDate.getOrDefault(date, List.of());
            if (rows.stream().anyMatch(row -> !row.getClockEvents().isEmpty())) {
                continue;
            }
            if (!rows.isEmpty()) {
                Attendance kept = rows.get(0);
                markAsLeave(kept, request.getId(), leaveType);
                attendanceRepository.save(kept);
                rows.stream().skip(1).filter(Attendance::isUntouchedAutoAbsence).forEach(attendanceRepository::delete);
                continue;
            }
            if (!homeResolved) {
                Long homeId = homeProjectId(employeeId, assigned.keySet());
                home = homeId != null ? assigned.get(homeId) : null;
                homeResolved = true;
            }
            if (home == null) {
                log.debug("Employee {} is on no open project, so leave request {} has no attendance row for {}",
                        employeeId, request.getId(), date);
                continue;
            }
            Attendance leaveDay = Attendance.builder()
                    .employeeId(employeeId)
                    .employeeName(request.getEmployee().getEmployeeName())
                    .attendanceDate(date)
                    .projectId(home.getId())
                    .projectName(home.getProjectName())
                    .organization(request.getOrganization())
                    .clockEvents(new ArrayList<>())
                    .regularizations(new ArrayList<>())
                    .movements(new ArrayList<>())
                    .build();
            markAsLeave(leaveDay, request.getId(), leaveType);
            attendanceRepository.save(leaveDay);
        }
    }

    /**
     * Takes a cancelled leave's days back off attendance: the LEAVE rows it wrote are removed. A
     * day that was in the past when the leave was cancelled is left with no row, since the sweep
     * only marks today and yesterday.
     */
    @Transactional
    public void releaseLeave(Long leaveRequestId) {
        Long orgId = TenantContext.getCurrentOrgId();
        for (Attendance row : attendanceRepository.findByLeaveIdAndOrganization_Id(leaveRequestId, orgId)) {
            if (row.getClockEvents().isEmpty() && row.getRegularizations().isEmpty()
                    && row.getMovements().isEmpty() && row.getAttachments().isEmpty()) {
                attendanceRepository.delete(row);
            } else {
                // Something hangs off the row, so it stays, without the leave it no longer has.
                log.warn("Attendance {} for cancelled leave request {} has activity on it; unlinking the leave "
                        + "rather than removing the row", row.getId(), leaveRequestId);
                row.setLeaveId(null);
                row.setLeaveType(null);
                attendanceRepository.save(row);
            }
        }
    }

    /**
     * Marks absent, in the current organization, every employee who was expected on a working day
     * (today or yesterday), has not clocked in on any project, is not on leave, and whose shift
     * start plus the settings' {@code autoMarkAbsentAfterHours} has passed by {@code now}.
     *
     * <p>Yesterday is looked at too, so a pass that did not run (a deploy, a restart) is made up
     * by the next one. Earlier days are not.
     *
     * <p>{@code now} is the wall time in the zone the shifts are read in, worked out by the caller,
     * and every comparison against it is made here rather than in SQL.
     *
     * @return How many absences were written.
     */
    @Transactional
    public int markAbsentees(LocalDateTime now) {
        Long orgId = TenantContext.getCurrentOrgId();
        List<ProjectAssignment> assignments = attendanceRepository.findProjectAssignments(
                orgId, FINISHED_PROJECTS, EXPECTED_AT_WORK);
        if (assignments.isEmpty()) {
            return 0;
        }
        Map<Long, List<ProjectAssignment>> byEmployee = assignments.stream()
                .collect(Collectors.groupingBy(ProjectAssignment::employeeId, LinkedHashMap::new, Collectors.toList()));

        LocalDate today = now.toLocalDate();
        LocalDate yesterday = today.minusDays(1);
        Set<LocalDate> nonWorking = workingCalendar.nonWorkingDays(yesterday, today);
        Map<Long, Optional<AttendanceSettings>> settingsByProject = new HashMap<>();
        Map<Long, ProjectAssignment> homeByEmployee = new HashMap<>();

        int marked = 0;
        for (LocalDate date : List.of(yesterday, today)) {
            if (nonWorking.contains(date)) {
                continue;
            }
            Set<Long> accountedFor = new HashSet<>(attendanceRepository.findEmployeeIdsWithAttendanceOn(orgId, date));
            accountedFor.addAll(leaveCalendarRepository.findEmployeeIdsOnLeave(orgId, date));

            for (Map.Entry<Long, List<ProjectAssignment>> entry : byEmployee.entrySet()) {
                Long employeeId = entry.getKey();
                if (accountedFor.contains(employeeId)) {
                    continue;
                }
                ProjectAssignment any = entry.getValue().get(0);
                if (any.joiningDate() != null && any.joiningDate().toLocalDate().isAfter(date)) {
                    continue;
                }
                ProjectAssignment home = homeByEmployee.computeIfAbsent(employeeId, id -> homeAssignment(id, entry.getValue()));
                Optional<AttendanceSettings> settings = settingsByProject.computeIfAbsent(home.projectId(),
                        projectId -> effectiveSettings(orgId, projectId));
                if (settings.isEmpty() || settings.get().getAutoMarkAbsentAfterHours() == null) {
                    continue;
                }
                ShiftTiming defaultShift = settings.get().getDefaultShiftTiming();
                LocalTime shiftStart = home.shiftStart() != null ? home.shiftStart()
                        : defaultShift != null ? defaultShift.getStartTime() : null;
                Long shiftId = home.shiftId() != null ? home.shiftId()
                        : defaultShift != null ? defaultShift.getId() : null;
                if (shiftStart == null) {
                    continue;
                }
                LocalDateTime cutoff = date.atTime(shiftStart).plusHours(settings.get().getAutoMarkAbsentAfterHours());
                if (now.isBefore(cutoff)) {
                    continue;
                }
                marked += attendanceRepository.insertAutoMarkedAbsence(orgId, employeeId, home.employeeName(), date,
                        home.projectId(), home.projectName(), shiftId,
                        "Marked absent automatically: no clock-in by " + cutoff.toLocalTime(),
                        LocalDateTime.now());
            }
        }
        return marked;
    }

    /**
     * The employee's home project among the ones given: the one they last attended in person, or
     * failing that the lowest id. Null when none is given.
     */
    Long homeProjectId(Long employeeId, Collection<Long> assignedProjectIds) {
        if (assignedProjectIds.isEmpty()) {
            return null;
        }
        List<Long> lastAttended = attendanceRepository.findProjectIdsLastAttended(
                employeeId, assignedProjectIds, PageRequest.of(0, 1));
        if (!lastAttended.isEmpty()) {
            return lastAttended.get(0);
        }
        return assignedProjectIds.stream().min(Comparator.naturalOrder()).orElse(null);
    }

    private ProjectAssignment homeAssignment(Long employeeId, List<ProjectAssignment> assignments) {
        Long homeId = homeProjectId(employeeId, assignments.stream().map(ProjectAssignment::projectId).toList());
        return assignments.stream()
                .filter(assignment -> assignment.projectId().equals(homeId))
                .findFirst()
                .orElse(assignments.get(0));
    }

    private Optional<AttendanceSettings> effectiveSettings(Long orgId, Long projectId) {
        try {
            return Optional.of(settingsService.resolveEffectiveSettings(orgId, projectId));
        } catch (ResourceNotFoundException e) {
            return Optional.empty();
        }
    }

    private static void markAsLeave(Attendance row, Long leaveRequestId, String leaveType) {
        row.setStatus(AttendanceStatus.LEAVE);
        row.setLeaveId(leaveRequestId);
        row.setLeaveType(leaveType);
        row.setApprovalStatus(ApprovalStatus.APPROVED);
        row.setAutoMarked(false);
    }

    private static boolean isHalfDay(LeaveRequest request, LocalDate date) {
        if (date.equals(request.getStartDate()) && isHalf(request.getStartHalfDayType())) {
            return true;
        }
        return date.equals(request.getEndDate()) && isHalf(request.getEndHalfDayType());
    }

    private static boolean isHalf(HalfDayType type) {
        return type != null && type != HalfDayType.FULL_DAY;
    }
}
