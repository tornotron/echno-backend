package org.tornotron.echno_backend.finance.invoice.repositories;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.finance.invoice.domain.Invoice;

import java.util.Optional;
import java.util.UUID;

/**
 * Reads and writes for customer (accounts-receivable) invoices.
 *
 * <p>The list read goes through {@link JpaSpecificationExecutor}, whose
 * {@code findAll(Specification, Pageable)} is a criteria query on the entity and therefore carries
 * the Hibernate {@code orgFilter} declared on {@link Invoice}. That is what keeps one tenant's
 * listing from enumerating another's, and it is why the filters are built as predicates rather
 * than as derived query methods: a derived method per filter combination multiplies the surface
 * that has to be proven scoped, and it cannot express two filters at once without a method for
 * every pair.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice> {

    /**
     * Org-scoped lookup by id with the lines, their revenue accounts and the customer fetched.
     * Uses JPQL rather than a primary-key {@code find()} so the {@code orgFilter} is applied.
     */
    @EntityGraph(attributePaths = {"lines", "lines.revenueAccount", "customer"})
    @Query("SELECT i FROM Invoice i WHERE i.id = :id")
    Optional<Invoice> findByIdWithLines(@Param("id") UUID id);

    /**
     * The highest invoice sequence the organization holds, in the earlier {@code INV-2026-000012}
     * shape and the current GST {@code SCH/0012/2027} shape, or 0. The floor for the next invoice
     * number. Receivable records numbered {@code SCH-AR-0001/2027} are another series and are not
     * read; the ones raised before that series existed carry GST-shape numbers and are, so no
     * number of theirs is issued again. Digits go through DECIMAL, never straight to an integer, which CockroachDB can read
     * as octal (see {@code LeaveRequestRepository#findHighestRequestSequence}).
     */
    @Query(value = "SELECT CAST(COALESCE(MAX(CAST(CASE "
            + "WHEN invoice_number ~ '^INV-[0-9]{4}-[0-9]{1,18}$' THEN split_part(invoice_number, '-', 3) "
            + "ELSE split_part(invoice_number, '/', 2) END AS DECIMAL)), 0) AS INT8) "
            + "FROM invoices "
            + "WHERE organization_id = :orgId "
            + "AND (invoice_number ~ '^INV-[0-9]{4}-[0-9]{1,18}$' "
            + "OR invoice_number ~ '^[A-Z0-9]{2,5}/[0-9]{1,18}/([0-9]{2}|[0-9]{4})$')",
            nativeQuery = true)
    long findHighestInvoiceSequence(@Param("orgId") Long organizationId);

    /**
     * The highest sequence among the organization's receivable records raised from construction
     * invoices, {@code SCH-AR-0007/2027} or {@code SCH-AR-0007/03/2027}, or 0. The floor for the next
     * one. Digits go through DECIMAL, as above.
     */
    @Query(value = "SELECT CAST(COALESCE(MAX(CAST("
            + "split_part(split_part(invoice_number, '/', 1), '-', 3) AS DECIMAL)), 0) AS INT8) "
            + "FROM invoices "
            + "WHERE organization_id = :orgId "
            + "AND invoice_number ~ '^[A-Z0-9]{2,5}-AR-[0-9]{1,18}(/[0-9]{2})?/[0-9]{4}$'",
            nativeQuery = true)
    long findHighestLinkedReceivableSequence(@Param("orgId") Long organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.id = :id")
    Optional<Invoice> findByIdForUpdate(@Param("id") UUID id);
}
