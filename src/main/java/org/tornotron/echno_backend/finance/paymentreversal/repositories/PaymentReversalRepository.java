package org.tornotron.echno_backend.finance.paymentreversal.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalStatus;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.domain.PaymentReversal;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PaymentReversalRepository
        extends JpaRepository<PaymentReversal, UUID>, JpaSpecificationExecutor<PaymentReversal> {

    Optional<PaymentReversal> findByIdAndOrganization_Id(UUID id, Long organizationId);

    /** The decision paths lock the row, so two approvers cannot both execute the reversal. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM PaymentReversal r WHERE r.id = :id AND r.organization.id = :orgId")
    Optional<PaymentReversal> lockByIdAndOrganizationId(@Param("id") UUID id, @Param("orgId") Long orgId);

    Optional<PaymentReversal> findFirstByOrganization_IdAndPaymentTypeAndPaymentIdAndStatusIn(
            Long organizationId, PaymentReversalType paymentType, UUID paymentId,
            Collection<PaymentReversalStatus> statuses);

    boolean existsByOrganization_IdAndPaymentTypeAndPaymentIdAndStatusIn(
            Long organizationId, PaymentReversalType paymentType, UUID paymentId,
            Collection<PaymentReversalStatus> statuses);

    /** The open statuses, for the one-open-request rule. */
    Set<PaymentReversalStatus> OPEN = Set.of(PaymentReversalStatus.PENDING,
            PaymentReversalStatus.AWAITING_SECOND_APPROVAL);

    static Specification<PaymentReversal> inOrganization(Long organizationId) {
        return (root, query, cb) -> cb.equal(root.get("organization").get("id"), organizationId);
    }
}
