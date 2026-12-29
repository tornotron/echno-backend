package org.tornotron.echno_backend.leave;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import org.tornotron.echno_backend.people.service.LeaveDayFact;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface LeaveCalendarRepository extends JpaRepository<LeaveCalendar, Long> {

    List<LeaveCalendar> findByLeaveRequestId(Long leaveRequestId);

    void deleteByLeaveRequestId(Long leaveRequestId);

    @Query("SELECT lc FROM LeaveCalendar lc " +
           "WHERE lc.organization.id = :orgId " +
           "AND lc.leaveDate >= :startDate " +
           "AND lc.leaveDate <= :endDate " +
           "ORDER BY lc.leaveDate ASC, lc.employeeName ASC, lc.id ASC")
    List<LeaveCalendar> findByOrganizationAndDateRange(
            @Param("orgId") Long organizationId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("SELECT lc FROM LeaveCalendar lc " +
           "WHERE lc.organization.id = :orgId " +
           "AND lc.department = :department " +
           "AND lc.leaveDate >= :startDate " +
           "AND lc.leaveDate <= :endDate " +
           "ORDER BY lc.leaveDate ASC, lc.employeeName ASC, lc.id ASC")
    List<LeaveCalendar> findByOrganizationAndDepartmentAndDateRange(
            @Param("orgId") Long organizationId,
            @Param("department") String department,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("SELECT lc FROM LeaveCalendar lc " +
           "WHERE lc.employee.id = :employeeId " +
           "AND lc.leaveDate >= :startDate " +
           "AND lc.leaveDate <= :endDate " +
           "ORDER BY lc.leaveDate ASC, lc.id ASC")
    List<LeaveCalendar> findByEmployeeAndDateRange(
            @Param("employeeId") Long employeeId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("SELECT lc FROM LeaveCalendar lc " +
           "WHERE lc.employee.id IN :employeeIds " +
           "AND lc.leaveDate >= :startDate " +
           "AND lc.leaveDate <= :endDate " +
           "ORDER BY lc.leaveDate ASC, lc.employeeName ASC, lc.id ASC")
    List<LeaveCalendar> findByEmployeeIdsAndDateRange(
            @Param("employeeIds") List<Long> employeeIds,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    List<LeaveCalendar> findByEmployeeIdAndLeaveDate(Long employeeId, LocalDate leaveDate);

    @Query("SELECT COUNT(DISTINCT lc.employee.id) FROM LeaveCalendar lc " +
           "WHERE lc.organization.id = :orgId " +
           "AND lc.leaveDate = :date")
    long countEmployeesOnLeaveByOrgAndDate(
            @Param("orgId") Long organizationId,
            @Param("date") LocalDate date);

    /** Every employee in the organization with approved leave on the date, whole day or half. */
    @Query("SELECT DISTINCT lc.employee.id FROM LeaveCalendar lc " +
           "WHERE lc.organization.id = :orgId " +
           "AND lc.leaveDate = :date")
    List<Long> findEmployeeIdsOnLeave(
            @Param("orgId") Long organizationId,
            @Param("date") LocalDate date);

    /** {@link #findEmployeeIdsOnLeave(Long, LocalDate)}, among the given employees only. */
    @Query("SELECT DISTINCT lc.employee.id FROM LeaveCalendar lc " +
           "WHERE lc.organization.id = :orgId " +
           "AND lc.leaveDate = :date " +
           "AND lc.employee.id IN :employeeIds")
    List<Long> findEmployeeIdsOnLeave(
            @Param("orgId") Long organizationId,
            @Param("date") LocalDate date,
            @Param("employeeIds") Collection<Long> employeeIds);

    /** Every approved leave day on the given dates, whole or half, for the People dashboard. */
    @Query("SELECT new org.tornotron.echno_backend.people.service.LeaveDayFact(lc.leaveDate, lc.employee.id, lc.dayType) "
            + "FROM LeaveCalendar lc WHERE lc.organization.id = :orgId AND lc.leaveDate IN :dates")
    List<LeaveDayFact> findLeaveDayFacts(@Param("orgId") Long orgId, @Param("dates") Collection<LocalDate> dates);
}
