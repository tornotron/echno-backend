package org.tornotron.echno_backend.purchaseOrder;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.purchaseOrder.dto.PurchaseOrderStatsDto;
import org.tornotron.echno_backend.purchaseOrder.enums.PurchaseOrderStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Purchase order figures for the purchase order screens (#1130), counted in the database over the
 * listing's own access filter, so a caller limited to some projects gets figures for those and
 * zeros when they reach none.
 */
@Service
public class PurchaseOrderStatsService {

    /** Placed and still waiting for goods. */
    static final Set<PurchaseOrderStatus> OPEN = EnumSet.of(PurchaseOrderStatus.APPROVED,
            PurchaseOrderStatus.SENT_TO_VENDOR, PurchaseOrderStatus.PARTIALLY_RECEIVED);

    /** Orders whose value no longer counts. */
    static final Set<PurchaseOrderStatus> VOID = EnumSet.of(PurchaseOrderStatus.CANCELLED, PurchaseOrderStatus.REVERSED);

    private final EntityManager entityManager;
    private final PurchaseOrderAccess purchaseOrderAccess;
    private final CurrentEmployeeService currentEmployee;
    private final Clock siteClock;

    public PurchaseOrderStatsService(EntityManager entityManager, PurchaseOrderAccess purchaseOrderAccess,
                                     CurrentEmployeeService currentEmployee, @SiteClock Clock siteClock) {
        this.entityManager = entityManager;
        this.purchaseOrderAccess = purchaseOrderAccess;
        this.currentEmployee = currentEmployee;
        this.siteClock = siteClock;
    }

    /**
     * The ordered value of every purchase order the caller may read, or null when they may read
     * none, so "not yours to see" is not reported as nothing ordered. The vendor figures show it.
     */
    @Transactional(readOnly = true)
    public BigDecimal visibleOrderedValue() {
        if (purchaseOrderAccess.filter(AccessPermission.READ).isEmpty()) {
            return null;
        }
        return stats(null, null, false).orderedValue();
    }

    /**
     * @param projectId only this project's orders; null for every project the caller reaches
     * @param vendorId  only the orders placed on this vendor
     * @param mine      only the orders the caller raised
     */
    @Transactional(readOnly = true)
    public PurchaseOrderStatsDto stats(Long projectId, Long vendorId, boolean mine) {
        AccessFilter visible = purchaseOrderAccess.filter(AccessPermission.READ);
        Long raisedBy = mine ? currentEmployee.currentEmployee().map(Employee::getId).orElse(null) : null;
        Specification<PurchaseOrder> spec;
        if (visible.isEmpty() || (mine && raisedBy == null)) {
            spec = (root, query, cb) -> cb.disjunction();
        } else {
            spec = PurchaseOrderAccess.admittedBy(visible);
            if (projectId != null) {
                spec = spec.and((root, query, cb) -> cb.equal(root.get("project").get("id"), projectId));
            }
            if (vendorId != null) {
                spec = spec.and((root, query, cb) -> cb.equal(root.get("vendor").get("id"), vendorId));
            }
            if (raisedBy != null) {
                spec = spec.and((root, query, cb) -> cb.equal(root.get("createdBy").get("id"), raisedBy));
            }
        }
        LocalDateTime startOfToday = LocalDate.now(siteClock).atStartOfDay();
        Map<PurchaseOrderStatus, Long> byStatus = SpecificationAggregates.tally(PurchaseOrderStatus.class);
        long total = 0;
        long overdue = 0;
        BigDecimal value = BigDecimal.ZERO;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, PurchaseOrder.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<PurchaseOrder> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<PurchaseOrder> root, AbstractQuery<?> query,
                                                        CriteriaBuilder cb) {
                        return List.of(cb.count(root),
                                cb.sum(cb.<Integer>selectCase()
                                        .when(cb.lessThan(root.<LocalDateTime>get("expectedDeliveryDate"), startOfToday), 1)
                                        .otherwise(0)),
                                cb.sum(root.<BigDecimal>get("totalAmount")));
                    }
                })) {
            PurchaseOrderStatus status = (PurchaseOrderStatus) row.get(0);
            long count = SpecificationAggregates.asLong(row.get(1));
            SpecificationAggregates.add(byStatus, status, count);
            total += count;
            if (OPEN.contains(status)) {
                overdue += SpecificationAggregates.asLong(row.get(2));
            }
            if (!VOID.contains(status) && row.get(3) != null) {
                value = value.add((BigDecimal) row.get(3));
            }
        }
        long open = OPEN.stream().mapToLong(status -> byStatus.getOrDefault(status, 0L)).sum();
        return new PurchaseOrderStatsDto(total,
                SpecificationAggregates.breakdown(PurchaseOrderStatus.class, byStatus, Enum::name),
                open, overdue, value);
    }
}
