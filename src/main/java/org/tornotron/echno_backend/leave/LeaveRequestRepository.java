package org.tornotron.echno_backend.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, Long> {

    List<LeaveRequest> findByEmployeeId(Long employeeId);

    /**
     * The highest sequence among this organization's request numbers, or 0 when there is none.
     * Both shapes the allocator has issued count: the current {@code SCH-LR-0042/2027} (with or
     * without the month, under any prefix the organization has had) and the earlier per-year
     * {@code LR-2026-000007}, since the counter that issues the current shape continued from the
     * highest earlier one. A number in any other shape cannot be produced by the allocator, so it
     * cannot collide with one it issues and is left out.
     *
     * <p>The digits go through DECIMAL on their way to a number. CockroachDB parses a string cast
     * straight to an integer with the base taken from its prefix, so the zero padding made
     * {@code 000010} read as octal 8 and {@code 000008} fail outright, which turned every create
     * in an organization holding {@code LR-<year>-000008} into a 409 (#875). A DECIMAL cast is
     * always base 10. The digit run is capped at 18 so the result always fits in INT8.
     */
    @Query(value = "SELECT CAST(COALESCE(MAX(CAST(CASE "
            + "WHEN request_number ~ '^LR-[0-9]{4}-[0-9]{1,18}$' THEN split_part(request_number, '-', 3) "
            + "ELSE split_part(split_part(request_number, '/', 1), '-', 3) END AS DECIMAL)), 0) AS INT8) "
            + "FROM leave_request "
            + "WHERE organization_id = :orgId "
            + "AND (request_number ~ '^LR-[0-9]{4}-[0-9]{1,18}$' "
            + "OR request_number ~ '^[A-Z0-9]{2,5}-LR-[0-9]{1,18}(/[0-9]{2})?/[0-9]{4}$')",
            nativeQuery = true)
    long findHighestRequestSequence(@Param("orgId") Long organizationId);


    Optional<LeaveRequest> findByIdAndOrganization_Id(Long id, Long organizationId);

    /**
     * Loads a leave request under a pessimistic write lock so concurrent
     * approve/reject actions on the same request serialize: the second waits for
     * the first to commit, then sees the updated status and is rejected by the
     * pending-approval guard instead of double-processing (double balance
     * deduction / advancing the chain twice).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM LeaveRequest r WHERE r.id = :id AND r.organization.id = :orgId")
    Optional<LeaveRequest> lockByIdAndOrganizationId(@Param("id") Long id, @Param("orgId") Long orgId);

    Page<LeaveRequest> findByEmployeeId(Long employeeId, Pageable pageable);

    List<LeaveRequest> findByEmployeeIdAndStatus(Long employeeId, LeaveStatus status);

    Page<LeaveRequest> findByEmployeeIdAndStatus(Long employeeId, LeaveStatus status, Pageable pageable);

    List<LeaveRequest> findByOrganizationId(Long organizationId);

    Page<LeaveRequest> findByOrganizationId(Long organizationId, Pageable pageable);

    /**
     * The organization's requests, optionally of one status, that overlap the window: the leave
     * ends on or after {@code from} and starts on or before {@code to}. The caller always passes
     * both dates, putting a far past or far future date in place of an open end, so no date is
     * ever bound as null.
     */
    @Query("SELECT lr FROM LeaveRequest lr " +
           "WHERE lr.organization.id = :orgId " +
           "AND (:status IS NULL OR lr.status = :status) " +
           "AND lr.endDate >= :from " +
           "AND lr.startDate <= :to")
    Page<LeaveRequest> findByOrganizationFiltered(
            @Param("orgId") Long organizationId,
            @Param("status") LeaveStatus status,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    @Query("SELECT lr FROM LeaveRequest lr " +
           "WHERE lr.organization.id = :orgId " +
           "AND (:status IS NULL OR lr.status = :status) " +
           "AND lr.endDate >= :from " +
           "AND lr.startDate <= :to")
    List<LeaveRequest> findByOrganizationFiltered(
            @Param("orgId") Long organizationId,
            @Param("status") LeaveStatus status,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Sort sort);

    List<LeaveRequest> findByCurrentApproverId(Long approverId);

    List<LeaveRequest> findByCurrentApproverIdAndStatus(Long approverId, LeaveStatus status);

    Page<LeaveRequest> findByCurrentApproverIdAndStatus(Long approverId, LeaveStatus status, Pageable pageable);

    @Query("SELECT DISTINCT lr FROM LeaveRequest lr " +
           "JOIN lr.approvals la " +
           "WHERE la.approver.id = :approverId")
    List<LeaveRequest> findDistinctByApproverParticipation(@Param("approverId") Long approverId);

    @Query("SELECT lr FROM LeaveRequest lr WHERE lr.employee.id = :employeeId " +
           "AND lr.status NOT IN ('CANCELLED', 'REJECTED', 'WITHDRAWN') " +
           "AND (:excludeRequestId IS NULL OR lr.id != :excludeRequestId) " +
           "AND ((lr.startDate <= :endDate AND lr.endDate >= :startDate))")
    List<LeaveRequest> findOverlappingRequests(
            @Param("employeeId") Long employeeId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            @Param("excludeRequestId") Long excludeRequestId);

    @Query("SELECT COALESCE(SUM(lr.totalDays), 0) FROM LeaveRequest lr " +
           "WHERE lr.employee.id = :employeeId " +
           "AND lr.leavePolicy.id = :policyId " +
           "AND lr.status = 'APPROVED' " +
           "AND YEAR(lr.startDate) + CASE WHEN lr.leavePolicy.leaveYearStartMonth > 1 " +
           "AND MONTH(lr.startDate) >= lr.leavePolicy.leaveYearStartMonth THEN 1 ELSE 0 END = :year")
    Double sumApprovedDaysByEmployeePolicyYear(
            @Param("employeeId") Long employeeId,
            @Param("policyId") Long policyId,
            @Param("year") Integer year);

    /**
     * Days on one employee's requests under one policy, in the given statuses, that start in
     * {@code year} before {@code before}: the leave that draws on carried-forward credit ahead of
     * its expiry date. A request that starts before the date and ends after it counts in full,
     * because it was booked while the carried credit was still spendable. With
     * {@code excludeRequestId} the request being edited is left out; pass null to count all.
     *
     * <p>{@link LeaveCarryService} asks for APPROVED only when it posts an expiry, and for
     * APPROVED and PENDING_APPROVAL when it decides what a new booking may still use.
     */
    @Query("SELECT COALESCE(SUM(lr.totalDays), 0) FROM LeaveRequest lr " +
           "WHERE lr.employee.id = :employeeId " +
           "AND lr.leavePolicy.id = :policyId " +
           "AND lr.status IN :statuses " +
           "AND YEAR(lr.startDate) + CASE WHEN lr.leavePolicy.leaveYearStartMonth > 1 " +
           "AND MONTH(lr.startDate) >= lr.leavePolicy.leaveYearStartMonth THEN 1 ELSE 0 END = :year " +
           "AND lr.startDate < :before " +
           "AND (:excludeRequestId IS NULL OR lr.id <> :excludeRequestId)")
    Double sumDaysStartingBefore(
            @Param("employeeId") Long employeeId,
            @Param("policyId") Long policyId,
            @Param("year") Integer year,
            @Param("before") LocalDate before,
            @Param("statuses") Collection<LeaveStatus> statuses,
            @Param("excludeRequestId") Long excludeRequestId);

    @Query("SELECT COALESCE(SUM(lr.totalDays), 0) FROM LeaveRequest lr " +
           "WHERE lr.employee.id = :employeeId " +
           "AND lr.leavePolicy.id = :policyId " +
           "AND lr.status = 'PENDING_APPROVAL' " +
           "AND YEAR(lr.startDate) + CASE WHEN lr.leavePolicy.leaveYearStartMonth > 1 " +
           "AND MONTH(lr.startDate) >= lr.leavePolicy.leaveYearStartMonth THEN 1 ELSE 0 END = :year")
    Double sumPendingDaysByEmployeePolicyYear(
            @Param("employeeId") Long employeeId,
            @Param("policyId") Long policyId,
            @Param("year") Integer year);

    @Query("SELECT lr FROM LeaveRequest lr WHERE lr.employee.id = :employeeId " +
           "AND lr.startDate >= :startDate AND lr.endDate <= :endDate")
    List<LeaveRequest> findByEmployeeIdAndDateRange(
            @Param("employeeId") Long employeeId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("SELECT lr FROM LeaveRequest lr " +
           "WHERE lr.status = 'APPROVED' " +
           "AND lr.endDate = :date")
    List<LeaveRequest> findApprovedRequestsEndingOnDate(@Param("date") LocalDate date);

    @Query("SELECT lr FROM LeaveRequest lr " +
           "WHERE lr.employee.id = :employeeId " +
           "AND lr.status = 'APPROVED' " +
           "AND lr.endDate >= :currentDate")
    List<LeaveRequest> findOngoingApprovedLeaves(
            @Param("employeeId") Long employeeId,
            @Param("currentDate") LocalDate currentDate);

    boolean existsByEmployeeIdAndStatusAndEndDateGreaterThanEqual(
            Long employeeId, LeaveStatus status, LocalDate date);

    @Query("SELECT lr FROM LeaveRequest lr " +
           "WHERE lr.organization.id = :orgId " +
           "AND lr.status IN :statuses " +
           "AND lr.startDate >= :startDate " +
           "AND lr.startDate <= :endDate")
    Page<LeaveRequest> findByOrganizationAndStatusAndDateRange(
            @Param("orgId") Long organizationId,
            @Param("statuses") List<LeaveStatus> statuses,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            Pageable pageable);

    long countByCurrentApproverIdAndStatus(Long approverId, LeaveStatus status);
}
