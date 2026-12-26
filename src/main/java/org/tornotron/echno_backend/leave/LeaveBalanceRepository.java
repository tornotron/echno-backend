package org.tornotron.echno_backend.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LeaveBalanceRepository extends JpaRepository<LeaveBalance, Long> {

    Optional<LeaveBalance> findByEmployeeIdAndLeavePolicyIdAndYear(Long employeeId, Long policyId, Integer year);

    /** Last recorded credit when no row was opened during an intervening cycle. */
    Optional<LeaveBalance> findFirstByEmployeeIdAndLeavePolicyIdAndYearLessThanOrderByYearDesc(
            Long employeeId, Long policyId, Integer year);

    /**
     * Loads a leave balance with a pessimistic write lock (SELECT ... FOR UPDATE)
     * so concurrent adjustments to the same balance serialize instead of reading
     * the same accrued/used values and overwriting each other (which erased
     * adjustments and could overdraw the balance).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT lb FROM LeaveBalance lb WHERE lb.employee.id = :employeeId "
            + "AND lb.leavePolicy.id = :policyId AND lb.year = :year")
    Optional<LeaveBalance> lockByEmployeeIdAndLeavePolicyIdAndYear(
            @Param("employeeId") Long employeeId, @Param("policyId") Long policyId,
            @Param("year") Integer year);

    /**
     * Creates the employee's row for a policy and year with every figure at its column default
     * (zero), unless the row already exists. Two transactions opening the same row at once both
     * succeed: the second waits for the first and then inserts nothing, where a plain insert
     * would fail the second on the unique constraint. Used by the balance read path,
     * which then takes the row lock and computes the figures itself.
     *
     * @return 1 when this call created the row, 0 when it already existed.
     */
    @Modifying
    @Query(value = "INSERT INTO leave_balance (employee_id, leave_policy_id, organization_id, year) "
            + "VALUES (:employeeId, :policyId, :organizationId, :year) "
            + "ON CONFLICT (employee_id, leave_policy_id, year) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(
            @Param("employeeId") Long employeeId, @Param("policyId") Long policyId,
            @Param("organizationId") Long organizationId, @Param("year") Integer year);

    List<LeaveBalance> findByEmployeeIdAndYear(Long employeeId, Integer year);

    List<LeaveBalance> findByEmployeeId(Long employeeId);

    @Query("SELECT lb FROM LeaveBalance lb " +
           "JOIN lb.leavePolicy lp " +
           "WHERE lb.employee.id = :employeeId " +
           "AND lb.year = :year " +
           "AND lp.isActive = true " +
           "ORDER BY lp.displayOrder ASC")
    List<LeaveBalance> findActiveBalancesByEmployeeAndYear(
            @Param("employeeId") Long employeeId,
            @Param("year") Integer year);

    @Query("SELECT lb FROM LeaveBalance lb " +
           "JOIN lb.employee e " +
           "WHERE e.organization.id = :orgId " +
           "AND lb.year = :year")
    List<LeaveBalance> findByOrganizationIdAndYear(
            @Param("orgId") Long organizationId,
            @Param("year") Integer year);

    boolean existsByEmployeeIdAndLeavePolicyIdAndYear(Long employeeId, Long policyId, Integer year);

    @Query("SELECT COALESCE(SUM(lb.used), 0) FROM LeaveBalance lb " +
           "WHERE lb.employee.id = :employeeId AND lb.year = :year")
    Double sumUsedByEmployeeAndYear(@Param("employeeId") Long employeeId, @Param("year") Integer year);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<LeaveBalance> findByEmployeeIdAndLeavePolicyIdAndYearGreaterThanOrderByYearDesc(
            Long employeeId, Long policyId, Integer year);
}
