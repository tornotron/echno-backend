package org.tornotron.echno_backend.finance.construction;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.approval.SelfApprovalPolicy;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.finance.construction.ConstructionPostingProperties;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.finance.construction.dtos.ConstructionInvoiceDto;
import org.tornotron.echno_backend.finance.construction.dtos.ConstructionInvoiceLineRequest;
import org.tornotron.echno_backend.finance.construction.dtos.CreateConstructionInvoiceRequest;
import org.tornotron.echno_backend.finance.construction.dtos.UpdateConstructionInvoiceRequest;
import org.tornotron.echno_backend.finance.construction.mapper.ConstructionInvoiceMapperImpl;
import org.tornotron.echno_backend.finance.construction.repositories.ConstructionInvoiceRepository;
import org.tornotron.echno_backend.finance.construction.service.ConstructionInvoiceService;
import org.tornotron.echno_backend.finance.invoice.InvoicePostingProperties;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapperImpl;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end exercise of the construction invoice CRUD path against a real
 * CockroachDB: create computes the money totals from the line items, get and list
 * return them, update recomputes them, and the org filter keeps one tenant's
 * invoices invisible to another.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionRetryTemplate.class, TransactionalWorkRunner.class, SimpleMeterRegistry.class,
        ConstructionInvoiceService.class, ConstructionInvoiceMapperImpl.class,
        org.tornotron.echno_backend.finance.invoice.service.InvoiceService.class,
        org.tornotron.echno_backend.finance.invoice.mapper.InvoiceMapperImpl.class,
        TenantEntityHelper.class, DocumentNumberAllocator.class, JpaAuditingConfig.class,
        JournalPostingService.class, JournalEntryMapperImpl.class, ConstructionPostingProperties.class,
        InvoicePostingProperties.class, UserContextService.class,
        org.tornotron.echno_backend.finance.posting.service.PostingAccountResolver.class,
        org.tornotron.echno_backend.finance.settings.FinanceSettingsService.class,
        SelfApprovalPolicy.class, OrganizationSecurityService.class,
        org.tornotron.echno_backend.user.UserNameDirectory.class})
class ConstructionInvoiceServiceIT extends AbstractIntegrationTest {

    /** No caller here holds the self-approval permission, as no caller held the system-admin role. */
    @MockitoBean
    private CallerAccess callerAccess;

    @Autowired
    private ConstructionInvoiceService service;

    @Autowired
    private ConstructionInvoiceRepository invoiceRepo;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgAId;
    private Long orgBId;
    private Long projectId;

    // The tenant seed (orgs + project) must be committed, not held in the test's
    // rolled-back transaction: the document number is drawn in its own transaction, so
    // the counter insert commits in a separate transaction that only sees
    // committed rows. The invoice itself stays in the rolled-back test transaction.
    @BeforeEach
    void seed() {
        TenantContext.clear();
        inCommittedTx(() -> {
            Organization orgA = persistOrganization("Org A");
            Organization orgB = persistOrganization("Org B");
            // Prefixes are committed with the organizations, as the start-up backfill or a first
            // numbered document commits them in production. Stored by an outward invoice inside the
            // test's transaction instead, the organization row would stay locked, and a bill drawn
            // later in that transaction, in a transaction of its own, would wait on it.
            orgA.setDocumentNumberPrefix("ORGA");
            orgB.setDocumentNumberPrefix("ORGB");

            Project project = new Project();
            project.setProjectName("Tower A");
            project.setOrganization(orgA);
            entityManager.persist(project);

            entityManager.flush();
            orgAId = orgA.getId();
            orgBId = orgB.getId();
            projectId = project.getId();
        });

        TenantContext.setCurrentOrgId(orgAId);
    }

    @AfterEach
    void cleanup() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
        // Invoice numbers are drawn in the test's own transaction (gap-free numbering), and the
        // counter and organization rows stay locked until it ends. End it, rolled back, before the
        // committed seed is deleted, or the delete waits on those locks.
        if (TestTransaction.isActive()) {
            TestTransaction.flagForRollback();
            TestTransaction.end();
        }
        TenantContext.clear();
        if (orgAId == null && orgBId == null) {
            return;
        }
        // Committed seed rows survive the test rollback, so remove them by hand in
        // FK-safe order (also clears the committed document_number_sequence rows).
        inCommittedTx(() -> {
            deleteForOrgs("DELETE FROM construction_invoice_lines WHERE invoice_id IN "
                    + "(SELECT id FROM construction_invoices WHERE organization_id IN (:a,:b))");
            deleteForOrgs("DELETE FROM construction_invoices WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM document_number_sequence WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM project WHERE organization_id IN (:a,:b)");
            deleteForOrgs("DELETE FROM organization WHERE id IN (:a,:b)");
        });
    }

    private void deleteForOrgs(String sql) {
        entityManager.createNativeQuery(sql)
                .setParameter("a", orgAId)
                .setParameter("b", orgBId)
                .executeUpdate();
    }

    private void inCommittedTx(Runnable work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> work.run());
    }

    @Test
    void create_get_list_update_computesTotalsAndScopesByTenant() {
        CreateConstructionInvoiceRequest createReq = new CreateConstructionInvoiceRequest(
                ConstructionInvoiceType.SALES,
                projectId,
                null, null, null,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 8, 31),
                "Net 30", "Bank Transfer", "29ABCDE1234F1Z5", "GST",
                "First running bill", "Standard terms apply",
                List.of(
                        new ConstructionInvoiceLineRequest("Cement supply", bd("2"), "nos",
                                bd("100"), bd("18"), null, null, null, null, null),
                        new ConstructionInvoiceLineRequest("Steel supply", bd("1"), "lot",
                                bd("50"), bd("18"), bd("10"), null, null, null, null)
                )
        );

        // create - totals computed from the lines, status forced to DRAFT/UNPAID
        ConstructionInvoiceDto created = service.create(createReq);
        assertThat(created.status()).isEqualTo(ConstructionInvoiceStatus.DRAFT);
        assertThat(created.paymentStatus()).isEqualTo(ConstructionPaymentStatus.UNPAID);
        assertThat(created.invoiceNumber()).matches("[A-Z0-9]{2,5}/C\\d{4,}/\\d{4}");
        assertThat(created.lines()).hasSize(2);
        assertThat(created.subtotal()).isEqualByComparingTo(bd("250"));
        assertThat(created.discountAmount()).isEqualByComparingTo(bd("5"));
        assertThat(created.taxAmount()).isEqualByComparingTo(bd("44.1"));
        assertThat(created.totalAmount()).isEqualByComparingTo(bd("289.1"));
        assertThat(created.paidAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(created.balanceAmount()).isEqualByComparingTo(bd("289.1"));

        UUID id = created.id();

        // get
        ConstructionInvoiceDto fetched = service.findById(id);
        assertThat(fetched.id()).isEqualTo(id);
        assertThat(fetched.totalAmount()).isEqualByComparingTo(bd("289.1"));
        assertThat(fetched.lines()).hasSize(2);

        entityManager.flush();
        entityManager.clear();

        Pageable pageable = PageRequest.of(0, 10);

        // tenant scoping - invisible to another organization
        enableOrgFilter(orgBId);
        assertThat(service.findAll(null, null, null, null, pageable).getTotalElements()).isZero();
        assertThat(invoiceRepo.findByIdWithLines(id)).isEmpty();

        // visible and listable to the owning organization
        disableOrgFilter();
        enableOrgFilter(orgAId);
        assertThat(service.findAll(null, null, null, null, pageable).getTotalElements()).isEqualTo(1);
        assertThat(service.findAll(projectId, null, ConstructionInvoiceStatus.DRAFT,
                ConstructionInvoiceType.SALES, pageable).getTotalElements()).isEqualTo(1);
        assertThat(invoiceRepo.findByIdWithLines(id)).isPresent();
        disableOrgFilter();

        // update - status set directly, totals recomputed from the new single line
        UpdateConstructionInvoiceRequest updateReq = new UpdateConstructionInvoiceRequest(
                ConstructionInvoiceType.SALES,
                ConstructionInvoiceStatus.SENT,
                ConstructionPaymentStatus.UNPAID,
                projectId,
                null, null, null,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 8, 31),
                null,
                "Net 30", "Bank Transfer", "29ABCDE1234F1Z5", "GST",
                "Revised running bill", "Standard terms apply",
                List.of(
                        new ConstructionInvoiceLineRequest("Cement supply", bd("3"), "nos",
                                bd("100"), bd("18"), null, null, null, null, null)
                )
        );

        ConstructionInvoiceDto updated = service.update(id, updateReq);
        assertThat(updated.status()).isEqualTo(ConstructionInvoiceStatus.SENT);
        assertThat(updated.lines()).hasSize(1);
        // The replaced line must be flushed so it carries a generated id; otherwise
        // the client-side parser rejects the null id and the update looks failed.
        assertThat(updated.lines().getFirst().id()).isNotNull();
        assertThat(updated.subtotal()).isEqualByComparingTo(bd("300"));
        assertThat(updated.taxAmount()).isEqualByComparingTo(bd("54"));
        assertThat(updated.discountAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(updated.totalAmount()).isEqualByComparingTo(bd("354"));
        assertThat(updated.balanceAmount()).isEqualByComparingTo(bd("354"));
    }

    @Test
    void outwardInvoicesTakeTheGstSeriesAndBillsTheirOwn() {
        ConstructionInvoiceDto sales = service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));
        ConstructionInvoiceDto service_ = service.create(createRequest(ConstructionInvoiceType.SERVICE, LocalDate.of(2027, 1, 5)));
        ConstructionInvoiceDto purchase = service.create(createRequest(ConstructionInvoiceType.PURCHASE, LocalDate.of(2027, 1, 5)));
        ConstructionInvoiceDto expense = service.create(createRequest(ConstructionInvoiceType.EXPENSE, LocalDate.of(2027, 1, 5)));

        assertThat(sales.invoiceNumber()).matches("[A-Z0-9]{2,5}/C0001/2027");
        assertThat(service_.invoiceNumber()).matches("[A-Z0-9]{2,5}/C0002/2027");
        assertThat(purchase.invoiceNumber()).matches("[A-Z0-9]{2,5}-PB-0001/2027");
        assertThat(expense.invoiceNumber()).matches("[A-Z0-9]{2,5}-EB-0001/2027");
    }

    @Test
    void aBillCannotBeTurnedIntoAnOutwardInvoice() {
        ConstructionInvoiceDto purchase = service.create(createRequest(ConstructionInvoiceType.PURCHASE, LocalDate.of(2027, 1, 5)));

        assertThatThrownBy(() -> service.update(purchase.id(),
                updateRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5))))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("PB series");
        // Sales to service stays in the outward series, so it is allowed.
        ConstructionInvoiceDto sales = service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));
        assertThat(service.update(sales.id(), updateRequest(ConstructionInvoiceType.SERVICE, LocalDate.of(2027, 1, 5)))
                .invoiceNumber()).isEqualTo(sales.invoiceNumber());
    }

    @Test
    void anIssueDateEditStaysInTheYearItsNumberCarries() {
        ConstructionInvoiceDto created = service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));

        assertThatThrownBy(() -> service.update(created.id(),
                updateRequest(ConstructionInvoiceType.SALES, LocalDate.of(2026, 12, 31))))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("within 2027")
                .hasMessageContaining(created.invoiceNumber());

        ConstructionInvoiceDto moved = service.update(created.id(),
                updateRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 11, 20)));
        assertThat(moved.issueDate()).isEqualTo(LocalDate.of(2027, 11, 20));
        assertThat(moved.invoiceNumber()).isEqualTo(created.invoiceNumber());
    }

    /**
     * Outward construction invoice numbers are gap-free: a create that fails after drawing its
     * number (notes too long for the column, refused at commit) gives it back.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aCreateThatFailsAfterDrawingItsNumberLeavesNoGap() {
        ConstructionInvoiceDto first = service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));

        assertThatThrownBy(() -> service.create(failingAtCommit())).isInstanceOf(RuntimeException.class);
        ConstructionInvoiceDto next = service.create(createRequest(ConstructionInvoiceType.SERVICE, LocalDate.of(2027, 1, 5)));

        assertThat(first.invoiceNumber()).endsWith("/C0001/2027");
        assertThat(next.invoiceNumber()).endsWith("/C0002/2027");
    }

    /** Parallel outward creates, every other one failing at commit: exactly 1..k, no gap, no duplicate. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentCreates_withSomeFailing_numberExactlyOneToK() throws Exception {
        int callers = 8;
        CountDownLatch startLine = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int caller = 0; caller < callers; caller++) {
                boolean fails = caller % 2 == 1;
                Callable<String> create = () -> {
                    TenantContext.setCurrentOrgId(orgAId);
                    try {
                        startLine.await();
                        return service.create(fails ? failingAtCommit()
                                : createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5))).invoiceNumber();
                    } finally {
                        TenantContext.clear();
                    }
                };
                results.add(pool.submit(create));
            }
            startLine.countDown();

            List<String> numbers = new ArrayList<>();
            int failed = 0;
            for (int caller = 0; caller < callers; caller++) {
                try {
                    numbers.add(results.get(caller).get(120, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    assertThat(caller % 2).as("only the creates meant to fail fail: %s", e.getCause()).isEqualTo(1);
                    failed++;
                }
            }

            assertThat(failed).isEqualTo(callers / 2);
            assertThat(numbers).doesNotHaveDuplicates();
            assertThat(numbers.stream()
                    .map(number -> Integer.parseInt(number.split("/")[1].substring(1)))
                    .sorted().toList())
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, numbers.size()).boxed().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    /** An outward counter left behind the numbers already issued moves past them on the next create. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anOutwardCounterLeftBehindTheIssuedNumbers_movesPastThem() {
        service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));
        service.create(createRequest(ConstructionInvoiceType.SERVICE, LocalDate.of(2027, 1, 5)));
        inCommittedTx(() -> entityManager.createNativeQuery(
                "UPDATE document_counter SET last_allocated = 0 WHERE organization_id = :org "
                        + "AND document_type = 'CONSTRUCTION_INVOICE'")
                .setParameter("org", orgAId).executeUpdate());

        ConstructionInvoiceDto next = service.create(createRequest(ConstructionInvoiceType.SALES, LocalDate.of(2027, 1, 5)));

        assertThat(next.invoiceNumber()).isEqualTo("ORGA/C0003/2027");
    }

    /** An outward create that passes every check and fails only when the row is written at commit. */
    private CreateConstructionInvoiceRequest failingAtCommit() {
        LocalDate issueDate = LocalDate.of(2027, 1, 5);
        return new CreateConstructionInvoiceRequest(ConstructionInvoiceType.SALES, projectId, null, null, null,
                issueDate, issueDate.plusDays(60),
                "Net 30", "Bank Transfer", "29ABCDE1234F1Z5", "GST", "x".repeat(1100), null,
                List.of(new ConstructionInvoiceLineRequest("Cement supply", bd("1"), "nos",
                        bd("100"), bd("18"), null, null, null, null, null)));
    }

    private CreateConstructionInvoiceRequest createRequest(ConstructionInvoiceType type, LocalDate issueDate) {
        return new CreateConstructionInvoiceRequest(type, projectId, null, null, null,
                issueDate, issueDate.plusDays(60),
                "Net 30", "Bank Transfer", "29ABCDE1234F1Z5", "GST", null, null,
                List.of(new ConstructionInvoiceLineRequest("Cement supply", bd("1"), "nos",
                        bd("100"), bd("18"), null, null, null, null, null)));
    }

    private UpdateConstructionInvoiceRequest updateRequest(ConstructionInvoiceType type, LocalDate issueDate) {
        return new UpdateConstructionInvoiceRequest(type, ConstructionInvoiceStatus.DRAFT,
                ConstructionPaymentStatus.UNPAID, projectId, null, null, null,
                issueDate, issueDate.plusDays(60), null,
                "Net 30", "Bank Transfer", "29ABCDE1234F1Z5", "GST", null, null,
                List.of(new ConstructionInvoiceLineRequest("Cement supply", bd("1"), "nos",
                        bd("100"), bd("18"), null, null, null, null, null)));
    }

    private void enableOrgFilter(Long orgId) {
        entityManager.unwrap(Session.class)
                .enableFilter("orgFilter")
                .setParameter("organizationId", orgId);
    }

    private void disableOrgFilter() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
    }

    private Organization persistOrganization(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress(name + " address");
        org.setOrganizationEmail(name.replace(" ", "").toLowerCase() + "@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
