package org.tornotron.echno_backend.finance.construction.repositories;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.tornotron.echno_backend.finance.construction.domain.ConstructionInvoice;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface ConstructionInvoiceRepository
        extends JpaRepository<ConstructionInvoice, UUID>, JpaSpecificationExecutor<ConstructionInvoice> {

    /**
     * Org-scoped lookup by id with its lines eagerly fetched. Uses JPQL (not
     * {@code find()} by primary key) so the Hibernate {@code orgFilter} is applied,
     * preventing cross-tenant reads.
     */
    @EntityGraph(attributePaths = {"lines"})
    @Query("SELECT ci FROM ConstructionInvoice ci WHERE ci.id = :id")
    Optional<ConstructionInvoice> findByIdWithLines(@Param("id") UUID id);

    /**
     * Org-scoped lookup of the construction invoice that adopted a given AR invoice, if any.
     * At most one invoice can adopt an AR invoice: each approval raises its own. Used by the
     * AR module to refuse cancelling an invoice whose lifecycle another document owns.
     */
    /**
     * The highest outward (GST {@code C}) sequence the organization holds, or 0: the current
     * {@code SCH/C0012/2027} shape, and every earlier {@code CINV-2026-000012} number whatever its
     * type, as the outward series continues above all of them. The floor for the next outward
     * invoice number. Digits go through DECIMAL, never straight to an integer.
     */
    @Query(value = "SELECT CAST(COALESCE(MAX(CAST(CASE "
            + "WHEN invoice_number ~ '^CINV-[0-9]{4}-[0-9]{1,18}$' THEN split_part(invoice_number, '-', 3) "
            + "ELSE substring(split_part(invoice_number, '/', 2), 2) END AS DECIMAL)), 0) AS INT8) "
            + "FROM construction_invoices "
            + "WHERE organization_id = :orgId "
            + "AND (invoice_number ~ '^CINV-[0-9]{4}-[0-9]{1,18}$' "
            + "OR invoice_number ~ '^[A-Z0-9]{2,5}/C[0-9]{1,18}/([0-9]{2}|[0-9]{4})$')",
            nativeQuery = true)
    long findHighestOutwardInvoiceSequence(@Param("orgId") Long organizationId);

    @Query("SELECT ci FROM ConstructionInvoice ci WHERE ci.arInvoiceId = :arInvoiceId")
    Optional<ConstructionInvoice> findByArInvoiceId(@Param("arInvoiceId") UUID arInvoiceId);
}
