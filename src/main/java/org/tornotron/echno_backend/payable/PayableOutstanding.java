package org.tornotron.echno_backend.payable;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

import java.math.BigDecimal;

/**
 * What is still owed on the payables the caller may read, summed in the database (#1130). The
 * vendor figures show it, and it is the payables area's own filter that decides which payables
 * count, so a vendor reader never sees money from payables they could not open.
 */
@Component
public class PayableOutstanding {

    private final EntityManager entityManager;
    private final PayableAccess payableAccess;

    public PayableOutstanding(EntityManager entityManager, PayableAccess payableAccess) {
        this.entityManager = entityManager;
        this.payableAccess = payableAccess;
    }

    /**
     * The sum of recorded minus paid over the outstanding payables the caller may read, or null
     * when they may read none, so "not yours to see" is not reported as nothing owed.
     */
    @Transactional(readOnly = true)
    public BigDecimal visibleTotal() {
        AccessFilter visible = payableAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return null;
        }
        Specification<Payable> spec = PayableAccess.admittedBy(visible).and(PayableRepository.outstanding());
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<BigDecimal> query = cb.createQuery(BigDecimal.class);
        Root<Payable> root = query.from(Payable.class);
        Expression<BigDecimal> owed = cb.diff(root.<BigDecimal>get("amountRecorded"), root.<BigDecimal>get("amountPaid"));
        query.select(cb.sum(owed)).where(spec.toPredicate(root, query, cb));
        BigDecimal total = entityManager.createQuery(query).getSingleResult();
        return total == null ? BigDecimal.ZERO : total;
    }
}
