package org.tornotron.echno_backend.leave;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedEntity;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.organization.Organization;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One month of Earned Leave accrued by days worked, for one employee: the days worked that month,
 * the rate in force when it was posted, and the days it credited. Written once per employee, policy
 * and month, including a month that credited nothing, so the accrual job can run again over the
 * same months and credit none of them twice. A credit above zero is also an ACCRUAL row on the
 * leave ledger, linked here.
 */
@Entity
@Data
@NoArgsConstructor
@Table(name = "earned_leave_accrual", uniqueConstraints = @UniqueConstraint(
        name = "uk_earned_leave_accrual_period",
        columnNames = {"employee_id", "leave_policy_id", "period_year", "period_month"}))
@Filter(name = "orgFilter", condition = "organization_id = :organizationId")
public class EarnedLeaveAccrual implements TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "employee_id", nullable = false)
    private Employee employee;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "leave_policy_id", nullable = false)
    private LeavePolicy leavePolicy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "leave_balance_id", nullable = false)
    private LeaveBalance leaveBalance;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "leave_transaction_id")
    private LeaveTransaction leaveTransaction;

    @Column(name = "period_year", nullable = false)
    private Integer periodYear;

    @Column(name = "period_month", nullable = false)
    private Integer periodMonth;

    @Column(name = "days_worked", nullable = false)
    private Double daysWorked;

    @Column(name = "accrual_days", nullable = false)
    private Double accrualDays;

    @Column(name = "accrual_per_days_worked", nullable = false)
    private Integer accrualPerDaysWorked;

    @Column(name = "days_credited", nullable = false)
    private Double daysCredited;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
