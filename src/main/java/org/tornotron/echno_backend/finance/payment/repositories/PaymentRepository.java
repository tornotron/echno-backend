package org.tornotron.echno_backend.finance.payment.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.finance.payment.domain.Payment;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    @EntityGraph(attributePaths = {"allocations", "allocations.invoice", "customer", "companyBankAccount"})
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdWithDetails(@Param("id") UUID id);

    /** A payment of this organization with its allocations and their invoices, for a reversal to describe. */
    @EntityGraph(attributePaths = {"allocations", "allocations.invoice"})
    @Query("SELECT p FROM Payment p WHERE p.id = :id AND p.organization.id = :orgId")
    Optional<Payment> findByIdAndOrganizationId(@Param("id") UUID id, @Param("orgId") Long orgId);

    /**
     * The same payment, holding its row until the transaction ends. A reversal reads the payment's
     * state, decides on it and changes it, so two executions at once would otherwise both pass.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id AND p.organization.id = :orgId")
    Optional<Payment> lockByIdAndOrganizationId(@Param("id") UUID id, @Param("orgId") Long orgId);
}
