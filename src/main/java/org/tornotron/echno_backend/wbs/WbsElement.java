package org.tornotron.echno_backend.wbs;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UpdateTimestamp;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedEntity;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.indent.Indent;
import org.tornotron.echno_backend.materialConsumption.MaterialConsumption;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.payable.Payable;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrder;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.wbs.enums.WbsStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One node in a project's Work Breakdown Structure, the hierarchical decomposition of a
 * project into work packages.
 *
 * <p>Elements form a parent/child tree: {@code level} is the depth, {@code isLeaf} marks
 * nodes with no children, and {@code sortOrder} fixes sibling order. Budgeted and actual
 * cost, weight, and progress roll up from leaves to parents. The {@code wbs_code} is unique
 * within a project. Scoped to one organization by the {@code orgFilter} tenant filter.
 *
 * <p>A leaf element is also a schedule activity: planned dates ({@code startDate},
 * {@code endDate}), actuals, a forecast finish, a milestone flag, a responsible party and
 * {@link WbsDependency} links to other activities. See
 * {@code docs/specs/2026-09-28-work-progress-inspection.md}.
 */
@Entity
@Table(name = "wbs_element", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"project_id", "wbs_code"})
})
@Data
@NoArgsConstructor
@Filter(name = "orgFilter", condition = "organization_id = :organizationId")
public class WbsElement implements TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "wbs_code", nullable = false, length = 50)
    private String wbsCode;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "level", nullable = false)
    private Integer level = 0;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WbsStatus status = WbsStatus.NOT_STARTED;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "actual_start_date")
    private LocalDate actualStartDate;

    @Column(name = "actual_end_date")
    private LocalDate actualEndDate;

    // The revised finish once the activity is known to be late. It never moves endDate, which
    // stays the agreed date the delay is measured against.
    @Column(name = "forecast_end_date")
    private LocalDate forecastEndDate;

    // A zero-duration schedule point: planned start equals planned finish, and it is either
    // reached or not.
    @Column(name = "is_milestone", nullable = false)
    private Boolean isMilestone = false;

    // Who owns the activity: a person on the team, the sub-contract whose contractor executes
    // it, or both. Plain ids with foreign keys in the changelog.
    @Column(name = "responsible_employee_id")
    private Long responsibleEmployeeId;

    @Column(name = "responsible_sub_contract_id")
    private Long responsibleSubContractId;

    // Identifiers from the client's WBS sheet (ClickUp 14zdkkvwtnk). The Schedule ID (A010) names
    // the activity in predecessor and successor links and is unique within the project when given.
    // The work package says who carries the cost: OC for the owner's cost, P1 for a sub-contract
    // package. Done-by is the party as the sheet writes it (Owner, Designer, Civil labour).
    @Column(name = "schedule_id", length = 50)
    private String scheduleId;

    @Column(name = "work_package", length = 50)
    private String workPackage;

    @Column(name = "done_by")
    private String doneBy;

    @Column(name = "budgeted_cost", precision = 15, scale = 2)
    private BigDecimal budgetedCost = BigDecimal.ZERO;

    @Column(name = "actual_cost", precision = 15, scale = 2)
    private BigDecimal actualCost = BigDecimal.ZERO;

    @Column(name = "progress")
    private Double progress = 0.0;

    @Column(name = "weight")
    private Double weight = 1.0;

    @Column(name = "is_leaf", nullable = false)
    private Boolean isLeaf = true;

    @ManyToOne
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    private WbsElement parent;

    @OneToMany(mappedBy = "parent", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    private List<WbsElement> children = new ArrayList<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private Employee createdBy;

    @OneToMany(mappedBy = "wbsElement")
    private List<Task> tasks = new ArrayList<>();

    @OneToMany(mappedBy = "wbsElement")
    private List<MaterialConsumption> materialConsumptions = new ArrayList<>();

    @OneToMany(mappedBy = "wbsElement")
    private List<PurchaseOrder> purchaseOrders = new ArrayList<>();

    @OneToMany(mappedBy = "wbsElement")
    private List<Payable> payables = new ArrayList<>();

    @OneToMany(mappedBy = "wbsElement")
    private List<Indent> indents = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
