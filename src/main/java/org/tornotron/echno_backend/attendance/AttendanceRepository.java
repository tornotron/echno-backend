package org.tornotron.echno_backend.attendance;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.attendance.enums.AttendanceStatus;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.attendance.service.ProjectAssignment;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.people.service.ClockInFact;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Attendance rows.
 *
 * <p>{@link JpaSpecificationExecutor} is here for the approval queue added in issue #692:
 * {@code AttendanceApprovalQueueSpecifications} builds one predicate that both the listing and its
 * count are read through, so the badge and the list it labels cannot drift apart.
 */
public interface AttendanceRepository extends JpaRepository<Attendance, Long>,
        JpaSpecificationExecutor<Attendance> {

    /**
     * The filters of the project-day listing, shared by the listing and its figures (#1273) so the
     * two always count the same rows. The organization is applied by the tenant filter on the
     * session, for both alike.
     */
    String PROJECT_DAY_FILTERS = """
        WHERE a.projectId = :projectId
          AND a.attendanceDate = :date
          AND (:status IS NULL OR a.status = :status)
          AND (:approvalStatus IS NULL OR a.approvalStatus = :approvalStatus)
          AND (:requiresApproval IS NULL OR a.requiresGeofenceApproval = :requiresApproval)
          AND (:search IS NULL OR LOWER(a.employeeName) LIKE :search)
        """;

    Optional<Attendance> findByEmployeeIdAndAttendanceDateAndProjectId(
            Long employeeId, LocalDate attendanceDate, Long projectId);

    Optional<Attendance> findByIdAndOrganization_Id(Long id, Long organizationId);

    List<Attendance> findByEmployeeIdAndAttendanceDateBetween(
            Long employeeId, LocalDate from, LocalDate to);

    Page<Attendance> findByEmployeeIdAndAttendanceDateBetween(
            Long employeeId, LocalDate from, LocalDate to, Pageable pageable);

    Page<Attendance> findByProjectIdAndAttendanceDateBetween(
            Long projectId, LocalDate from, LocalDate to, Pageable pageable);

    Page<Attendance> findByProjectIdAndAttendanceDate(
            Long projectId, LocalDate date, Pageable pageable);

    Page<Attendance> findByApprovalStatus(ApprovalStatus status, Pageable pageable);

    /**
     * The project's day, narrowed by any combination of the optional filters.
     *
     * <p>{@code approvalStatus} and {@code requiresGeofenceApproval} are two different questions
     * and both are here because neither answers the other. Every record is created PENDING and
     * nothing moves it until somebody decides, so the approval status on its own separates the
     * decided days from the undecided ones and says nothing about which of the undecided ones
     * anybody has to look at. The flag is what marks a day held for a punch outside the geofence,
     * which is the small set. Asked together they are the site's outstanding work for that day.
     */
    @Query("SELECT a FROM Attendance a " + PROJECT_DAY_FILTERS)
    Page<Attendance> findWithFilters(
            @Param("projectId") Long projectId,
            @Param("date") LocalDate date,
            @Param("status") AttendanceStatus status,
            @Param("approvalStatus") ApprovalStatus approvalStatus,
            @Param("requiresApproval") Boolean requiresApproval,
            @Param("search") String search,
            Pageable pageable);

    /**
     * The figures behind {@link #findWithFilters}: one row per status and approval status found,
     * holding that pair, the number of records and the sum of their work minutes, over every
     * matching record and not one page of them.
     */
    @Query("SELECT a.status, a.approvalStatus, COUNT(a), SUM(COALESCE(a.totalWorkMinutes, 0)) "
            + "FROM Attendance a " + PROJECT_DAY_FILTERS
            + " GROUP BY a.status, a.approvalStatus")
    List<Object[]> countWithFilters(
            @Param("projectId") Long projectId,
            @Param("date") LocalDate date,
            @Param("status") AttendanceStatus status,
            @Param("approvalStatus") ApprovalStatus approvalStatus,
            @Param("requiresApproval") Boolean requiresApproval,
            @Param("search") String search);

    List<Attendance> findByEmployeeIdAndAttendanceDateBetweenAndStatus(
            Long employeeId, LocalDate from, LocalDate to, AttendanceStatus status);

    List<Attendance> findByOrganization_IdAndEmployeeIdAndAttendanceDateAndAutoMarkedTrue(
            Long organizationId, Long employeeId, LocalDate attendanceDate);

    List<Attendance> findByLeaveIdAndOrganization_Id(Long leaveId, Long organizationId);

    /**
     * Removes the employee's auto-marked absence for the day, when nobody has touched it since the
     * sweep wrote it: no clock event, correction, movement or attachment hangs off it. Flushed at
     * once, because Hibernate runs inserts before deletes, and the caller's next step is often a
     * new row with the same employee, date and project.
     *
     * @return How many rows were removed.
     */
    default int deleteAutoMarkedAbsences(Long organizationId, Long employeeId, LocalDate date) {
        List<Attendance> untouched = findByOrganization_IdAndEmployeeIdAndAttendanceDateAndAutoMarkedTrue(
                        organizationId, employeeId, date)
                .stream()
                .filter(Attendance::isUntouchedAutoAbsence)
                .toList();
        if (untouched.isEmpty()) {
            return 0;
        }
        deleteAll(untouched);
        flush();
        return untouched.size();
    }

    /** Every employee in the organization with any attendance row on the date, on any project. */
    @Query("""
        SELECT DISTINCT a.employeeId FROM Attendance a
        WHERE a.organization.id = :orgId AND a.attendanceDate = :date
        """)
    List<Long> findEmployeeIdsWithAttendanceOn(@Param("orgId") Long organizationId,
                                               @Param("date") LocalDate date);

    /** {@link #findEmployeeIdsWithAttendanceOn(Long, LocalDate)}, among the given employees only. */
    @Query("""
        SELECT DISTINCT a.employeeId FROM Attendance a
        WHERE a.organization.id = :orgId AND a.attendanceDate = :date AND a.employeeId IN :employeeIds
        """)
    List<Long> findEmployeeIdsWithAttendanceOn(@Param("orgId") Long organizationId,
                                               @Param("date") LocalDate date,
                                               @Param("employeeIds") Collection<Long> employeeIds);

    /**
     * The projects, among the ones given, the employee last attended in person: rows the sweep or
     * a leave wrote are left out, most recent first. Read with a page of one for the latest.
     */
    @Query("""
        SELECT a.projectId FROM Attendance a
        WHERE a.employeeId = :employeeId
          AND a.projectId IN :projectIds
          AND a.autoMarked = false
          AND a.leaveId IS NULL
        ORDER BY a.attendanceDate DESC, a.id DESC
        """)
    List<Long> findProjectIdsLastAttended(@Param("employeeId") Long employeeId,
                                          @Param("projectIds") Collection<Long> projectIds,
                                          Pageable pageable);

    /**
     * Each assignment of an employee in one of the given statuses to a project not in one of the
     * finished statuses, with what the sweep needs to know about the employee. Ordered by
     * employee, then project.
     */
    @Query("""
        SELECT new org.tornotron.echno_backend.attendance.service.ProjectAssignment(
                   p.id, p.projectName, e.id, e.employeeName, e.joiningDate, st.id, st.startTime)
        FROM Project p
        JOIN p.employees e
        LEFT JOIN e.shiftTiming st
        WHERE p.organization.id = :orgId
          AND (p.status IS NULL OR p.status NOT IN :finished)
          AND e.status IN :statuses
        ORDER BY e.id ASC, p.id ASC
        """)
    List<ProjectAssignment> findProjectAssignments(@Param("orgId") Long organizationId,
                                                   @Param("finished") Collection<ProjectCreationStatus> finished,
                                                   @Param("statuses") Collection<EmployeeStatus> statuses);

    /**
     * Writes an auto-marked absence. Does nothing when the employee already has a row for that day
     * on that project, so two replicas running the same pass cannot write it twice.
     *
     * @return 1 when the row was written, 0 when one was already there.
     */
    @Modifying
    @Query(value = """
        INSERT INTO attendance (employee_id, employee_name, attendance_date, project_id, project_name,
                                status, approval_status, shift_timing_id, remarks, organization_id,
                                auto_marked, created_at, updated_at)
        VALUES (:employeeId, :employeeName, :date, :projectId, :projectName,
                'ABSENT', 'APPROVED', :shiftTimingId, :remarks, :orgId,
                true, :now, :now)
        ON CONFLICT (employee_id, attendance_date, project_id) DO NOTHING
        """, nativeQuery = true)
    int insertAutoMarkedAbsence(@Param("orgId") Long organizationId,
                                @Param("employeeId") Long employeeId,
                                @Param("employeeName") String employeeName,
                                @Param("date") LocalDate date,
                                @Param("projectId") Long projectId,
                                @Param("projectName") String projectName,
                                @Param("shiftTimingId") Long shiftTimingId,
                                @Param("remarks") String remarks,
                                @Param("now") LocalDateTime now);

    /**
     * Every morning clock-in on the given dates, one fact per clock-in, for the People dashboard.
     * Each fact says whether the same attendance row has an evening clock-out, which is how the
     * dashboard tells who is still on site.
     */
    @Query("SELECT new org.tornotron.echno_backend.people.service.ClockInFact(a.attendanceDate, a.employeeId, "
            + "a.projectId, c.isWithinGeofence, "
            + "CASE WHEN EXISTS (SELECT o.id FROM ClockEvent o WHERE o.attendance = a AND o.eventType = :clockOut) "
            + "THEN true ELSE false END) "
            + "FROM Attendance a JOIN a.clockEvents c "
            + "WHERE a.organization.id = :orgId AND a.attendanceDate IN :dates AND c.eventType = :clockIn")
    List<ClockInFact> findClockInFacts(@Param("orgId") Long orgId,
                                       @Param("dates") Collection<LocalDate> dates,
                                       @Param("clockIn") ClockEventType clockIn,
                                       @Param("clockOut") ClockEventType clockOut);
}
