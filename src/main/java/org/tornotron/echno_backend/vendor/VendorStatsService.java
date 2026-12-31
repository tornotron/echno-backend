package org.tornotron.echno_backend.vendor;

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
import org.tornotron.echno_backend.payable.PayableOutstanding;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderStatsService;
import org.tornotron.echno_backend.vendor.dto.VendorStatsDto;
import org.tornotron.echno_backend.vendor.enums.VendorStatus;
import org.tornotron.echno_backend.vendor.enums.VendorType;

import java.util.List;
import java.util.Map;

/**
 * Vendor figures for the vendor screen (#1130), counted in the database.
 *
 * <p>Vendors are an organization-wide register: the listing returns every vendor of the request's
 * organization to a caller who may read vendors. The counts cover the same vendors. The money
 * figures come from the purchase order and payable areas, each over that area's own access filter,
 * so a vendor reader is told only about orders and payables they could open themselves.
 */
@Service
public class VendorStatsService {

    private final EntityManager entityManager;
    private final PurchaseOrderStatsService purchaseOrders;
    private final PayableOutstanding payables;

    public VendorStatsService(EntityManager entityManager, PurchaseOrderStatsService purchaseOrders,
                              PayableOutstanding payables) {
        this.entityManager = entityManager;
        this.purchaseOrders = purchaseOrders;
        this.payables = payables;
    }

    /** Figures over every vendor of the request's organization. */
    @Transactional(readOnly = true)
    public VendorStatsDto stats() {
        Long organizationId = TenantContext.getCurrentOrgId();
        Specification<Vendor> spec = organizationId == null
                ? (root, query, cb) -> cb.disjunction()
                : (root, query, cb) -> cb.equal(root.get("organization").get("id"), organizationId);
        Map<VendorStatus, Long> byStatus = SpecificationAggregates.tally(VendorStatus.class);
        Map<VendorType, Long> byType = SpecificationAggregates.tally(VendorType.class);
        long total = 0;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Vendor.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Vendor> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"), root.get("type"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Vendor> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root));
                    }
                })) {
            long count = SpecificationAggregates.asLong(row.get(2));
            SpecificationAggregates.add(byStatus, (VendorStatus) row.get(0), count);
            SpecificationAggregates.add(byType, (VendorType) row.get(1), count);
            total += count;
        }
        boolean anyOrganization = organizationId != null;
        return new VendorStatsDto(total,
                SpecificationAggregates.breakdown(VendorStatus.class, byStatus, Enum::name),
                SpecificationAggregates.breakdown(VendorType.class, byType, Enum::name),
                byStatus.getOrDefault(VendorStatus.ACTIVE, 0L),
                anyOrganization ? purchaseOrders.visibleOrderedValue() : null,
                anyOrganization ? payables.visibleTotal() : null);
    }
}
