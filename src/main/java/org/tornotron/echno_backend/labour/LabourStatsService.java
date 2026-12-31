package org.tornotron.echno_backend.labour;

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
import org.tornotron.echno_backend.labour.dto.LabourStatsDto;
import org.tornotron.echno_backend.labour.enums.EmploymentType;
import org.tornotron.echno_backend.labour.enums.Status;

import java.util.List;
import java.util.Map;

/**
 * Labour counts for the labour screen (#1130), counted in the database.
 *
 * <p>Labour is an organization-wide register: the listing returns every record of the request's
 * organization to a caller who may read labour, with no narrowing by project. The counts cover the
 * same records, with the organization stated in the query as well as applied by the tenant filter.
 */
@Service
public class LabourStatsService {

    private final EntityManager entityManager;

    public LabourStatsService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * @param projectId only the workers whose current project is this one; null for everyone
     */
    @Transactional(readOnly = true)
    public LabourStatsDto stats(Long projectId) {
        Long organizationId = TenantContext.getCurrentOrgId();
        Specification<Labour> spec = organizationId == null
                ? (root, query, cb) -> cb.disjunction()
                : (root, query, cb) -> cb.equal(root.get("organization").get("id"), organizationId);
        if (projectId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("currentProject").get("id"), projectId));
        }
        Map<Status, Long> byStatus = SpecificationAggregates.tally(Status.class);
        Map<EmploymentType, Long> byType = SpecificationAggregates.tally(EmploymentType.class);
        long total = 0;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Labour.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Labour> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"), root.get("employmentType"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Labour> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root));
                    }
                })) {
            long count = SpecificationAggregates.asLong(row.get(2));
            SpecificationAggregates.add(byStatus, (Status) row.get(0), count);
            SpecificationAggregates.add(byType, (EmploymentType) row.get(1), count);
            total += count;
        }
        return new LabourStatsDto(total,
                SpecificationAggregates.breakdown(Status.class, byStatus, Enum::name),
                SpecificationAggregates.breakdown(EmploymentType.class, byType, Enum::name),
                byStatus.getOrDefault(Status.ACTIVE, 0L),
                byStatus.getOrDefault(Status.ON_LEAVE, 0L));
    }
}
