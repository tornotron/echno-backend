package org.tornotron.echno_backend.leave;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface EarnedLeaveAccrualRepository extends JpaRepository<EarnedLeaveAccrual, UUID> {

    boolean existsByEmployeeIdAndLeavePolicyIdAndPeriodYearAndPeriodMonth(
            Long employeeId, Long policyId, Integer periodYear, Integer periodMonth);

    /** Days worked across the entries of one balance, that is one leave year. */
    @Query("SELECT COALESCE(SUM(a.daysWorked), 0) FROM EarnedLeaveAccrual a WHERE a.leaveBalance.id = :balanceId")
    Double sumDaysWorkedByBalance(@Param("balanceId") Long balanceId);

    /** Days credited across the entries of one balance, that is one leave year. */
    @Query("SELECT COALESCE(SUM(a.daysCredited), 0) FROM EarnedLeaveAccrual a WHERE a.leaveBalance.id = :balanceId")
    Double sumDaysCreditedByBalance(@Param("balanceId") Long balanceId);

    /** An employee's accrual entries, newest month first. */
    @Query("SELECT a FROM EarnedLeaveAccrual a WHERE a.employee.id = :employeeId "
            + "ORDER BY a.periodYear DESC, a.periodMonth DESC, a.id DESC")
    Page<EarnedLeaveAccrual> findByEmployee(@Param("employeeId") Long employeeId, Pageable pageable);
}
