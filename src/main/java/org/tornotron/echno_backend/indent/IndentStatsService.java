package org.tornotron.echno_backend.indent;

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
import org.tornotron.echno_backend.indent.dto.IndentStatsDto;
import org.tornotron.echno_backend.indent.enums.IndentStatus;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Indent counts for the indent screens (#1130), counted in the database over the listing's own
 * access filter, so a caller limited to some projects gets figures for those and zeros when they
 * reach none.
 */
@Service
public class IndentStatsService {

    /** Statuses of an indent still waiting for its material. */
    static final Set<IndentStatus> OPEN = EnumSet.of(IndentStatus.PENDING, IndentStatus.ORDERED, IndentStatus.DELAYED);

    private final EntityManager entityManager;
    private final IndentAccess indentAccess;
    private final CurrentEmployeeService currentEmployee;
    private final Clock siteClock;

    public IndentStatsService(EntityManager entityManager, IndentAccess indentAccess,
                              CurrentEmployeeService currentEmployee, @SiteClock Clock siteClock) {
        this.entityManager = entityManager;
        this.indentAccess = indentAccess;
        this.currentEmployee = currentEmployee;
        this.siteClock = siteClock;
    }

    /**
     * @param projectId only this project's indents; null for every project the caller reaches
     * @param mine      only the indents the caller raised
     */
    @Transactional(readOnly = true)
    public IndentStatsDto stats(Long projectId, boolean mine) {
        AccessFilter visible = indentAccess.filter(AccessPermission.READ);
        Long raisedBy = mine ? currentEmployee.currentEmployee().map(Employee::getId).orElse(null) : null;
        Specification<Indent> spec;
        if (visible.isEmpty() || (mine && raisedBy == null)) {
            spec = (root, query, cb) -> cb.disjunction();
        } else {
            spec = IndentAccess.admittedBy(visible);
            if (projectId != null) {
                spec = spec.and((root, query, cb) -> cb.equal(root.get("project").get("id"), projectId));
            }
            if (raisedBy != null) {
                spec = spec.and((root, query, cb) -> cb.equal(root.get("createdBy").get("id"), raisedBy));
            }
        }
        LocalDateTime startOfToday = LocalDate.now(siteClock).atStartOfDay();
        Map<IndentStatus, Long> byStatus = SpecificationAggregates.tally(IndentStatus.class);
        long total = 0;
        long overdue = 0;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Indent.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Indent> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Indent> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root),
                                cb.sum(cb.<Integer>selectCase()
                                        .when(cb.lessThan(root.<LocalDateTime>get("expectedOn"), startOfToday), 1)
                                        .otherwise(0)));
                    }
                })) {
            IndentStatus status = (IndentStatus) row.get(0);
            long count = SpecificationAggregates.asLong(row.get(1));
            SpecificationAggregates.add(byStatus, status, count);
            total += count;
            if (OPEN.contains(status)) {
                overdue += SpecificationAggregates.asLong(row.get(2));
            }
        }
        long open = OPEN.stream().mapToLong(status -> byStatus.getOrDefault(status, 0L)).sum();
        return new IndentStatsDto(total, SpecificationAggregates.breakdown(IndentStatus.class, byStatus, Enum::name),
                open, overdue);
    }
}
