package org.tornotron.echno_backend.subcontract;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.subcontract.dto.SubContractStatsDto;
import org.tornotron.echno_backend.subcontract.enums.SubContractStatus;
import org.tornotron.echno_backend.subcontract.enums.SubContractType;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Subcontract figures for the subcontract screen (#1130), counted in the database.
 *
 * <p>Subcontracts are an organization-wide register: the listing returns every subcontract of the
 * request's organization to a caller who may read construction, with no narrowing by project. The
 * figures cover the same records, with the organization stated in the query as well as applied by
 * the tenant filter.
 */
@Service
public class SubContractStatsService {

    /** Statuses whose contract value is committed. */
    static final Set<String> COMMITTED = Set.of(SubContractStatus.ACTIVE.value(), SubContractStatus.ON_HOLD.value(),
            SubContractStatus.COMPLETED.value(), SubContractStatus.EXPIRED.value());

    private final EntityManager entityManager;

    public SubContractStatsService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * @param projectId only the subcontracts on this project; null for every project
     */
    @Transactional(readOnly = true)
    public SubContractStatsDto stats(Long projectId) {
        Long organizationId = TenantContext.getCurrentOrgId();
        Specification<SubContract> spec = organizationId == null
                ? (root, query, cb) -> cb.disjunction()
                : (root, query, cb) -> cb.equal(root.get("organization").get("id"), organizationId);
        if (projectId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("projectId"), projectId));
        }
        Map<String, Long> byStatus = zeroed(SubContractStatus.wireValues());
        Map<String, Long> byType = zeroed(SubContractType.wireValues());
        long total = 0;
        BigDecimal committed = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal due = BigDecimal.ZERO;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, SubContract.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<SubContract> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"), root.get("type"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<SubContract> root, AbstractQuery<?> query,
                                                        CriteriaBuilder cb) {
                        return List.of(cb.count(root),
                                cb.sum(root.<BigDecimal>get("contractValue")),
                                cb.sum(root.<BigDecimal>get("totalPaid")),
                                cb.sum(root.<BigDecimal>get("totalDue")));
                    }
                })) {
            String status = (String) row.get(0);
            String type = (String) row.get(1);
            long count = SpecificationAggregates.asLong(row.get(2));
            total += count;
            byStatus.computeIfPresent(status == null ? "" : status, (key, sum) -> sum + count);
            byType.computeIfPresent(type == null ? "" : type, (key, sum) -> sum + count);
            if (status != null && COMMITTED.contains(status)) {
                committed = committed.add(money(row.get(3)));
            }
            paid = paid.add(money(row.get(4)));
            due = due.add(money(row.get(5)));
        }
        return new SubContractStatsDto(total, byStatus, byType,
                byStatus.getOrDefault(SubContractStatus.ACTIVE.value(), 0L), committed, paid, due);
    }

    /** Every key present at zero, in the given order. */
    private static Map<String, Long> zeroed(List<String> keys) {
        Map<String, Long> out = new LinkedHashMap<>();
        keys.forEach(key -> out.put(key, 0L));
        return out;
    }

    private static BigDecimal money(Object value) {
        return value == null ? BigDecimal.ZERO : (BigDecimal) value;
    }
}
