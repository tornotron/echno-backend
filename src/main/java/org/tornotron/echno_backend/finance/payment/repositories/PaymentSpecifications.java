package org.tornotron.echno_backend.finance.payment.repositories;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.finance.payment.domain.Payment;
import org.tornotron.echno_backend.finance.payment.domain.PaymentAllocation;
import org.tornotron.echno_backend.finance.payment.domain.PaymentStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Builds the optional list filters for customer payments as a JPA {@link Specification}.
 *
 * <p>Only a non-null filter becomes a predicate, so an omitted parameter leaves that dimension
 * unfiltered. The organization is a predicate of its own as well as the Hibernate {@code orgFilter}
 * on the request's session, so the list stays inside one tenant on a path where the filter is off,
 * as {@code PaymentReversalRepository.inOrganization} does for the reversal list.
 */
public final class PaymentSpecifications {

    private PaymentSpecifications() {
    }

    /**
     * The list filters, combined with AND.
     *
     * <p>The invoice filter is an EXISTS over the payment's allocations, so a payment split across
     * several invoices still comes back once.
     *
     * @param orgId      The organization whose payments are listed. Required.
     * @param invoiceId  Restrict to payments with an allocation to this invoice, or null.
     * @param customerId Restrict to payments from this customer, or null.
     * @param status     Restrict to POSTED or REVERSED payments, or null for both.
     * @param from       Earliest payment date, inclusive, or null.
     * @param to         Latest payment date, inclusive, or null.
     * @return A specification matching payments that satisfy every filter given.
     */
    public static Specification<Payment> withFilters(Long orgId, UUID invoiceId, UUID customerId,
                                                     PaymentStatus status, LocalDate from, LocalDate to) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("organization").get("id"), orgId));
            if (invoiceId != null) {
                Subquery<UUID> allocated = query.subquery(UUID.class);
                var allocation = allocated.from(PaymentAllocation.class);
                allocated.select(allocation.get("id")).where(
                        cb.equal(allocation.get("payment"), root),
                        cb.equal(allocation.get("invoice").get("id"), invoiceId));
                predicates.add(cb.exists(allocated));
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customer").get("id"), customerId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("paymentDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("paymentDate"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
