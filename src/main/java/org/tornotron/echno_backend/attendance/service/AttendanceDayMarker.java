package org.tornotron.echno_backend.attendance.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.Attendance;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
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
    private final AttendanceSettingsRepository settingsRepository;
    private final WorkingCalendarService workingCalendar;
    private final LeaveCalendarRepository leaveCalendarRepository;

    public AttendanceDayMarker(AttendanceRepository attendanceRepository,
                               ProjectRepository projectRepository,
                               AttendanceSettingsRepository settingsRepository,
                               WorkingCalendarService workingCalendar,
                               LeaveCalendarRepository leaveCalendarRepository) {
        this.attendanceRepository = attendanceRepository;
        this.projectRepository = projectRepository;
        this.settingsRepository = settingsRepository;
        this.workingCalendar = workingCalendar;
        this.leaveCalendarRepository = leaveCalendarRepository;
    }

    /**
     * Records an approved leave's whole working days as LEAVE.
     *
     * <p>Weekly offs and holidays are skipped, and so are half days: the employee works the other
     * half and clocks in for it as usual, and the leave calendar still shows the half.
     *
     * <p>Of the rows already there, only an absence the sweep wrote and nobody has touched since
     * becomes the leave day. Any other row is somebody's record (a clock-in, an absence an
     * administrator marked, a correction waiting on a decision), so the day is left as it is and
     * cancelling the leave later has nothing of theirs to remove. The leave calendar still shows
     * the day as leave.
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
            if (!rows.stream().allMatch(Attendance::isUntouchedAutoAbsence)) {
                continue;
            }
            if (!rows.isEmpty()) {
                Attendance kept = rows.get(0);
                markAsLeave(kept, request.getId(), leaveType);
                attendanceRepository.save(kept);
                rows.stream().skip(1).forEach(attendanceRepository::delete);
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
     * Takes a cancelled leave's days back off attendance: the LEAVE rows it wrote are removed. One
     * that somebody has since acted on, by marking the day absent for example, is kept and only
     * loses its link to the leave. A day that was in the past when the leave was cancelled is left
     * with no row, since the sweep only marks today and yesterday.
     */
    @Transactional
    public void releaseLeave(Long leaveRequestId) {
        Long orgId = TenantContext.getCurrentOrgId();
        for (Attendance row : attendanceRepository.findByLeaveIdAndOrganization_Id(leaveRequestId, orgId)) {
            if (row.getStatus() == AttendanceStatus.LEAVE && row.getClockEvents().isEmpty()
                    && row.getRegularizations().isEmpty() && row.getMovements().isEmpty()
                    && row.getAttachments().isEmpty()) {
                attendanceRepository.delete(row);
            } else {
                // Somebody acted on the row, so it stays, without the leave it no longer has.
                log.warn("Attendance {} for cancelled leave request {} has activity on it; unlinking the leave "
                        + "rather than removing the row", row.getId(), leaveRequestId);
                row.setLeaveId(null);
                row.setLeaveType(null);
                attendanceRepository.save(row);
            }
        }
    }

    /**
     * Who is due to be marked absent in the current organization at {@code now}: every employee who
     * was expected on a working day (today or yesterday), has no attendance on any project and no
     * leave, and whose shift start plus the settings' {@code autoMarkAbsentAfterHours} has passed on
     * at least one of their projects. {@link #markAbsent} settles which project is their home one.
     *
     * <p>Yesterday is looked at too, so a pass that did not run (a deploy, a restart) is made up
     * by the next one. Earlier days are not.
     *
     * <p>Until a cut-off has passed this reads the settings, the assignments and the holidays and
     * nothing for any one employee, so most passes of the day cost a handful of queries.
     *
     * <p>{@code now} is the wall time in the zone the shifts are read in, worked out by the caller,
     * and every comparison against it is made here rather than in SQL.
     *
     * <p>Two kinds of employee are never due, though the People dashboard counts both as expected:
     * one on half-day leave, since the settings do not say when the half they work begins, and one
     * on no open project, since an attendance row has to name a project.
     */
    @Transactional(readOnly = true)
    public List<DueAbsence> findDueAbsences(LocalDateTime now) {
        Long orgId = TenantContext.getCurrentOrgId();
        Map<Long, AttendanceSettings> settingsByProject = new HashMap<>();
        for (AttendanceSettings settings : settingsRepository.findByOrganizationIdAndIsActiveTrue(orgId)) {
            settingsByProject.putIfAbsent(settings.getProjectId(), settings);
        }
        if (settingsByProject.values().stream().noneMatch(AttendanceDayMarker::marksAbsences)) {
            return List.of();
        }

        Map<Long, List<ProjectAssignment>> byEmployee = attendanceRepository
                .findProjectAssignments(orgId, FINISHED_PROJECTS, EXPECTED_AT_WORK).stream()
                .collect(Collectors.groupingBy(ProjectAssignment::employeeId, LinkedHashMap::new, Collectors.toList()));
        LocalDate today = now.toLocalDate();
        LocalDate yesterday = today.minusDays(1);
        Set<LocalDate> nonWorking = workingCalendar.nonWorkingDays(yesterday, today);

        List<DueAbsence> due = new ArrayList<>();
        for (LocalDate date : List.of(yesterday, today)) {
            if (nonWorking.contains(date)) {
                continue;
            }
            List<DueAbsence> past = byEmployee.values().stream()
                    .filter(assignments -> hadJoinedBy(assignments.get(0), date))
                    .map(assignments -> absenceOn(date, assignments, settingsByProject))
                    .filter(absence -> absence.projects().stream().anyMatch(project -> project.isDue(now)))
                    .toList();
            if (past.isEmpty()) {
                continue;
            }
            Set<Long> accountedFor = new HashSet<>(attendanceRepository.findEmployeeIdsWithAttendanceOn(orgId, date));
            accountedFor.addAll(leaveCalendarRepository.findEmployeeIdsOnLeave(orgId, date));
            past.stream().filter(absence -> !accountedFor.contains(absence.employeeId())).forEach(due::add);
        }
        return due;
    }

    /**
     * Marks the given employees absent, each on their home project, if that project's cut-off has
     * passed. Whoever clocked in or had leave approved since {@link #findDueAbsences} read them is
     * left alone: that is checked again here, in the transaction that writes the rows.
     *
     * @return How many absences were written.
     */
    @Transactional
    public int markAbsent(List<DueAbsence> due, LocalDateTime now) {
        Long orgId = TenantContext.getCurrentOrgId();
        Map<LocalDate, List<DueAbsence>> byDate = due.stream()
                .collect(Collectors.groupingBy(DueAbsence::date, LinkedHashMap::new, Collectors.toList()));

        int marked = 0;
        for (Map.Entry<LocalDate, List<DueAbsence>> day : byDate.entrySet()) {
            LocalDate date = day.getKey();
            List<Long> employeeIds = day.getValue().stream().map(DueAbsence::employeeId).toList();
            Set<Long> accountedFor = new HashSet<>(
                    attendanceRepository.findEmployeeIdsWithAttendanceOn(orgId, date, employeeIds));
            accountedFor.addAll(leaveCalendarRepository.findEmployeeIdsOnLeave(orgId, date, employeeIds));

            for (DueAbsence absence : day.getValue()) {
                if (accountedFor.contains(absence.employeeId())) {
                    continue;
                }
                DueAbsence.OnProject home = homeProject(absence);
                if (!home.isDue(now)) {
                    continue;
                }
                marked += attendanceRepository.insertAutoMarkedAbsence(orgId, absence.employeeId(),
                        absence.employeeName(), date, home.projectId(), home.projectName(), home.shiftId(),
                        "Marked absent automatically: no clock-in by " + home.cutoff().toLocalTime(),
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

    private DueAbsence.OnProject homeProject(DueAbsence absence) {
        Long homeId = homeProjectId(absence.employeeId(),
                absence.projects().stream().map(DueAbsence.OnProject::projectId).toList());
        return absence.projects().stream()
                .filter(project -> project.projectId().equals(homeId))
                .findFirst()
                .orElse(absence.projects().get(0));
    }

    private static DueAbsence absenceOn(LocalDate date, List<ProjectAssignment> assignments,
                                        Map<Long, AttendanceSettings> settingsByProject) {
        ProjectAssignment any = assignments.get(0);
        List<DueAbsence.OnProject> projects = assignments.stream()
                .map(assignment -> onProject(date, assignment, settingsByProject))
                .toList();
        return new DueAbsence(any.employeeId(), any.employeeName(), date, projects);
    }

    /** The cut-off on one project: the employee's own shift start, or the settings' default shift's, plus the hours. */
    private static DueAbsence.OnProject onProject(LocalDate date, ProjectAssignment assignment,
                                                  Map<Long, AttendanceSettings> settingsByProject) {
        // A project's own settings, or failing that the organization's, which are the ones with no project.
        AttendanceSettings settings = settingsByProject.getOrDefault(assignment.projectId(), settingsByProject.get(null));
        ShiftTiming defaultShift = settings != null ? settings.getDefaultShiftTiming() : null;
        LocalTime shiftStart = assignment.shiftStart() != null ? assignment.shiftStart()
                : defaultShift != null ? defaultShift.getStartTime() : null;
        Long shiftId = assignment.shiftId() != null ? assignment.shiftId()
                : defaultShift != null ? defaultShift.getId() : null;
        LocalDateTime cutoff = settings != null && marksAbsences(settings) && shiftStart != null
                ? date.atTime(shiftStart).plusHours(settings.getAutoMarkAbsentAfterHours())
                : null;
        return new DueAbsence.OnProject(assignment.projectId(), assignment.projectName(), shiftId, cutoff);
    }

    private static boolean marksAbsences(AttendanceSettings settings) {
        return Boolean.TRUE.equals(settings.getAutoMarkAbsentEnabled()) && settings.getAutoMarkAbsentAfterHours() != null;
    }

    private static boolean hadJoinedBy(ProjectAssignment assignment, LocalDate date) {
        return assignment.joiningDate() == null || !assignment.joiningDate().toLocalDate().isAfter(date);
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
