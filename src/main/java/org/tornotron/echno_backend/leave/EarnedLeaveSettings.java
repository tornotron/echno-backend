package org.tornotron.echno_backend.leave;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UpdateTimestamp;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedEntity;
import org.tornotron.echno_backend.organization.Organization;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * An organization's Earned Leave rules: which policy is its Earned Leave, how that policy accrues
 * by days worked, and whether and from what balance it can be encashed. One row per organization.
 *
 * <p>The defaults are the product's: 0.5 day accrued per 20 days worked, encashment on from a
 * balance of 36 days with no cap per request. Each organization can change any of it.
 */
@Entity
@Data
@NoArgsConstructor
@Table(name = "earned_leave_settings")
@Filter(name = "orgFilter", condition = "organization_id = :organizationId")
public class EarnedLeaveSettings implements TenantScopedEntity {

    public static final double DEFAULT_ACCRUAL_DAYS = 0.5;
    public static final int DEFAULT_ACCRUAL_PER_DAYS_WORKED = 20;
    public static final double DEFAULT_ENCASHMENT_THRESHOLD = 36.0;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false, unique = true)
    private Organization organization;

    /** The policy that is the organization's Earned Leave. Null until one is chosen. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "leave_policy_id")
    private LeavePolicy leavePolicy;

    @Column(name = "accrual_enabled", nullable = false)
    private Boolean accrualEnabled = false;

    /** Days credited for each block of {@link #accrualPerDaysWorked} days worked. */
    @Column(name = "accrual_days", nullable = false)
    private Double accrualDays = DEFAULT_ACCRUAL_DAYS;

    @Column(name = "accrual_per_days_worked", nullable = false)
    private Integer accrualPerDaysWorked = DEFAULT_ACCRUAL_PER_DAYS_WORKED;

    @Column(name = "encashment_enabled", nullable = false)
    private Boolean encashmentEnabled = true;

    /** The Earned Leave balance an employee must hold before asking for encashment. */
    @Column(name = "encashment_threshold", nullable = false)
    private Double encashmentThreshold = DEFAULT_ENCASHMENT_THRESHOLD;

    /** The most days one request may encash. Null: up to the balance the employee can draw on. */
    @Column(name = "encashment_max_days_per_request")
    private Double encashmentMaxDaysPerRequest;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
