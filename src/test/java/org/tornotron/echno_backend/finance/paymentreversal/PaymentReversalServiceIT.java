package org.tornotron.echno_backend.finance.paymentreversal;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.approval.ApprovalParty;
import org.tornotron.echno_backend.common.approval.SelfApprovalPolicy;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.finance.bank.domain.CompanyBankAccount;
import org.tornotron.echno_backend.finance.construction.ConstructionPaymentMethod;
import org.tornotron.echno_backend.finance.construction.ConstructionPaymentType;
import org.tornotron.echno_backend.finance.construction.ConstructionPaymentVoucherStatus;
import org.tornotron.echno_backend.finance.construction.ConstructionPostingProperties;
import org.tornotron.echno_backend.finance.construction.domain.ConstructionPayment;
import org.tornotron.echno_backend.finance.construction.repositories.ConstructionPaymentRepository;
import org.tornotron.echno_backend.finance.construction.service.ConstructionPaymentReversals;
import org.tornotron.echno_backend.finance.invoice.InvoicePostingProperties;
import org.tornotron.echno_backend.finance.invoice.InvoiceStatus;
import org.tornotron.echno_backend.finance.invoice.dtos.CreateInvoiceRequest;
import org.tornotron.echno_backend.finance.invoice.dtos.InvoiceDto;
import org.tornotron.echno_backend.finance.invoice.mapper.InvoiceMapperImpl;
import org.tornotron.echno_backend.finance.invoice.service.InvoiceService;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.ledger.JournalStatus;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.domain.Customer;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapperImpl;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.finance.payment.dtos.PaymentDto;
import org.tornotron.echno_backend.finance.payment.dtos.RecordPaymentRequest;
import org.tornotron.echno_backend.finance.payment.mapper.PaymentMapperImpl;
import org.tornotron.echno_backend.finance.payment.service.CustomerReceiptReversals;
import org.tornotron.echno_backend.finance.payment.service.PaymentService;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.PaymentReversalDto;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.RequestPaymentReversalRequest;
import org.tornotron.echno_backend.finance.paymentreversal.mapper.PaymentReversalMapperImpl;
import org.tornotron.echno_backend.finance.paymentreversal.repositories.PaymentReversalRepository;
import org.tornotron.echno_backend.finance.paymentreversal.service.PaymentReversalService;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePayment;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePaymentSource;
import org.tornotron.echno_backend.finance.posting.service.PostingAccountResolver;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.modules.access.matrix.domain.AccessRole;
import org.tornotron.echno_backend.modules.access.matrix.repository.AccessFactsQueries;
import org.tornotron.echno_backend.modules.access.matrix.service.CachedAccessFactsSource;
import org.tornotron.echno_backend.modules.access.matrix.service.DatabaseAccessFactsSource;
import org.tornotron.echno_backend.modules.access.matrix.service.MatrixAccessService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.UserNameDirectory;
import org.tornotron.echno_backend.user.UserRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The payment reversal flow against a real CockroachDB and the real access matrix: the roles, their
 * grants and the facts the guard reads are rows here, so moving the second approval from one role to
 * another is a change of data and nothing else.
 *
 * <p>Each step runs in its own committed transaction, as in {@code PaymentServiceIT}: recording and
 * reversing a payment lock its invoices and drive the REQUIRES_NEW number generator, which would
 * deadlock against rows the never-committing test transaction holds. The rows are removed after
 * each test.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionRetryTemplate.class, TransactionalWorkRunner.class, SimpleMeterRegistry.class,
        InvoiceService.class, InvoiceMapperImpl.class, PaymentService.class, PaymentMapperImpl.class,
        JournalPostingService.class, JournalEntryMapperImpl.class, DocumentNumberAllocator.class,
        TenantEntityHelper.class, InvoicePostingProperties.class, JpaAuditingConfig.class,
        PostingAccountResolver.class, ConstructionPostingProperties.class,
        CustomerReceiptReversals.class, ConstructionPaymentReversals.class,
        AccessFactsQueries.class, DatabaseAccessFactsSource.class})
class PaymentReversalServiceIT extends AbstractIntegrationTest {

    private static final String AREA = PaymentReversalArea.AREA;

    @PersistenceContext
    private EntityManager em;

    @Autowired private PlatformTransactionManager txManager;
    @Autowired private InvoiceService invoiceService;
    @Autowired private PaymentService paymentService;
    /** Both payment sources, through the interface: their transactional proxies are JDK proxies. */
    @Autowired private List<ReversiblePaymentSource> sources;
    @Autowired private DatabaseAccessFactsSource database;
    @Autowired private ConstructionPaymentRepository voucherRepository;
    @Autowired private PaymentReversalRepository reversalRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TenantEntityHelper tenantEntityHelper;

    private final ConcurrentMapCacheManager cacheManager = new ConcurrentMapCacheManager();
    private UserContextService userContext;
    private PaymentReversalService service;

    private String run;
    private Long orgId;
    private Long otherOrgId;
    private Long projectA;
    private Long projectB;
    private UUID customerId;
    private UUID revenueId;
    private UUID bankAccountId;
    private UUID multiBillRoleOwnerRoleId;
    private UUID directorRoleId;

    private Employee projectManager;
    private Employee financeManager;
    private Employee secondFinanceManager;
    private Employee director;
    private Employee headOfAccounts;
    private Employee siteManagerOfA;
    private Employee outsider;
    /** Holds every reversal permission and the break-glass permission to approve their own documents. */
    private Employee breakGlass;
    private SelfApprovalPolicy selfApproval;
    private AccessGuard accessGuard;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        run = Long.toString(System.nanoTime());
        inTx(() -> {
            AccessFixtures fixtures = new AccessFixtures(em);
            Organization org = fixtures.organization("Reversal Org " + run);
            Organization other = fixtures.organization("Reversal Other " + run);
            Project a = fixtures.project(org, "Project A");
            Project b = fixtures.project(org, "Project B");

            AccessRole pm = role(fixtures, org, "project-manager",
                    PaymentReversalArea.READ, PaymentReversalArea.CREATE);
            AccessRole fm = role(fixtures, org, "finance-manager",
                    PaymentReversalArea.READ, PaymentReversalArea.CREATE, PaymentReversalArea.APPROVE);
            AccessRole md = role(fixtures, org, "management-director",
                    PaymentReversalArea.READ, PaymentReversalArea.APPROVE_MULTI_BILL);
            AccessRole hoa = role(fixtures, org, "head-of-accounts", PaymentReversalArea.READ);
            AccessRole controller = role(fixtures, org, "finance-controller", PaymentReversalArea.READ,
                    PaymentReversalArea.CREATE, PaymentReversalArea.APPROVE, PaymentReversalArea.APPROVE_MULTI_BILL);
            controller.grant(AccessPermission.of(SelfApprovalPolicy.BREAK_GLASS_AREA + ":"
                    + SelfApprovalPolicy.BREAK_GLASS_ACTION), AccessScope.ALL);
            AccessRole otherFm = role(fixtures, other, "finance-manager",
                    PaymentReversalArea.READ, PaymentReversalArea.CREATE, PaymentReversalArea.APPROVE,
                    PaymentReversalArea.APPROVE_MULTI_BILL);

            projectManager = person(fixtures, org, "pm", pm, null);
            financeManager = person(fixtures, org, "fm", fm, null);
            secondFinanceManager = person(fixtures, org, "fm2", fm, null);
            director = person(fixtures, org, "md", md, null);
            headOfAccounts = person(fixtures, org, "hoa", hoa, null);
            // A project manager whose role reaches project A only.
            siteManagerOfA = person(fixtures, org, "pm-a", pm, a.getId());
            outsider = person(fixtures, other, "outsider", otherFm, null);
            breakGlass = person(fixtures, org, "controller", controller, null);

            Customer customer = new Customer();
            customer.setCode("CUST-" + run.substring(run.length() - 6));
            customer.setName("Customer");
            customer.setActive(true);
            customer.setOrganization(org);
            em.persist(customer);
            // The AR control account is found by its default code in InvoicePostingProperties (1200).
            account(org, "1200", "Accounts Receivable", AccountType.ASSET);
            Account bankLedger = account(org, "1000", "Bank", AccountType.ASSET);
            Account revenue = account(org, "4000", "Revenue", AccountType.INCOME);
            CompanyBankAccount bank = new CompanyBankAccount();
            bank.setBankName("Test Bank");
            bank.setAccountNumber("00011122233");
            bank.setAccountHolderName("Echno");
            bank.setLedgerAccount(bankLedger);
            bank.setActive(true);
            bank.setOrganization(org);
            em.persist(bank);
            em.flush();

            orgId = org.getId();
            otherOrgId = other.getId();
            projectA = a.getId();
            projectB = b.getId();
            customerId = customer.getId();
            revenueId = revenue.getId();
            bankAccountId = bank.getId();
            multiBillRoleOwnerRoleId = hoa.getId();
            directorRoleId = md.getId();
            return null;
        });

        userContext = mock(UserContextService.class);
        MatrixAccessService accessService = new MatrixAccessService(
                new CachedAccessFactsSource(database, cacheManager), area -> area.equals(AREA));
        AccessGuard guard = new AccessGuard(
                new CurrentAccessSubject(new CurrentEmployeeService(userContext, employeeRepository)),
                accessService, area -> area.equals(AREA));
        selfApproval = new SelfApprovalPolicy(guard);
        accessGuard = guard;
        service = new PaymentReversalService(reversalRepository, new PaymentReversalMapperImpl(),
                sources, tenantEntityHelper, userContext, selfApproval, guard,
                new UserNameDirectory(userRepository));
        TenantContext.setCurrentOrgId(orgId);
    }

    @AfterEach
    void cleanup() {
        em.unwrap(Session.class).disableFilter("orgFilter");
        // Invoice numbers are drawn in the test's own transaction (gap-free numbering), and the
        // counter and organization rows stay locked until it ends. End it, rolled back, before the
        // committed seed is deleted, or the delete waits on those locks.
        if (TestTransaction.isActive()) {
            TestTransaction.flagForRollback();
            TestTransaction.end();
        }
        TenantContext.clear();
        if (orgId == null) {
            return;
        }
        for (Long org : List.of(orgId, otherOrgId)) {
            inTx(() -> {
                exec(org, "DELETE FROM payment_reversal WHERE organization_id = :org");
                exec(org, "DELETE FROM payment_allocations WHERE payment_id IN "
                        + "(SELECT id FROM payments WHERE organization_id = :org)");
                exec(org, "DELETE FROM payments WHERE organization_id = :org");
                exec(org, "DELETE FROM construction_payments WHERE organization_id = :org");
                exec(org, "DELETE FROM journal_entry_lines WHERE journal_entry_id IN "
                        + "(SELECT id FROM journal_entries WHERE organization_id = :org)");
                exec(org, "DELETE FROM journal_entries WHERE organization_id = :org");
                exec(org, "DELETE FROM invoice_lines WHERE invoice_id IN "
                        + "(SELECT id FROM invoices WHERE organization_id = :org)");
                exec(org, "DELETE FROM invoices WHERE organization_id = :org");
                exec(org, "DELETE FROM company_bank_accounts WHERE organization_id = :org");
                exec(org, "DELETE FROM document_number_sequence WHERE organization_id = :org");
                exec(org, "DELETE FROM accounts WHERE organization_id = :org");
                exec(org, "DELETE FROM customers WHERE organization_id = :org");
                exec(org, "DELETE FROM access_employee_role WHERE organization_id = :org");
                exec(org, "DELETE FROM access_role_grant WHERE role_id IN "
                        + "(SELECT id FROM access_role WHERE organization_id = :org)");
                exec(org, "DELETE FROM access_role WHERE organization_id = :org");
                exec(org, "DELETE FROM project WHERE organization_id = :org");
                List<?> users = em.createNativeQuery("SELECT user_id FROM employee WHERE organization_id = :org")
                        .setParameter("org", org).getResultList();
                exec(org, "DELETE FROM employee WHERE organization_id = :org");
                if (!users.isEmpty()) {
                    List<Long> ids = users.stream().map(user -> Long.valueOf(user.toString())).toList();
                    em.createNativeQuery("DELETE FROM user_identity WHERE user_id IN (:ids)")
                            .setParameter("ids", ids).executeUpdate();
                    em.createNativeQuery("DELETE FROM users_table WHERE id IN (:ids)")
                            .setParameter("ids", ids).executeUpdate();
                }
                exec(org, "DELETE FROM organization WHERE id = :org");
                return null;
            });
        }
    }

    // ---------------------------------------------------------------------------------------
    // Customer receipts
    // ---------------------------------------------------------------------------------------

    @Test
    void aSingleBillReceiptIsReversedOnTheFirstApproval() {
        InvoiceDto invoice = issueInvoice("100");
        PaymentDto payment = receive(invoice.id(), "40");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("PARTIALLY_PAID");

        PaymentReversalDto requested = as(projectManager, () -> service.request(receipt(payment)));
        assertThat(requested.status()).isEqualTo(PaymentReversalStatus.PENDING);
        assertThat(requested.billCount()).isEqualTo(1);
        assertThat(requested.needsSecondApproval()).isFalse();

        PaymentReversalDto approved = as(financeManager, () -> service.approve(requested.id()));

        assertThat(approved.status()).isEqualTo(PaymentReversalStatus.APPROVED);
        assertThat(approved.decidedBy()).isEqualTo(financeManager.getUser().getId());
        assertThat(approved.reversalJournalEntryId()).isNotNull();
        assertThat(paymentStatus(payment.id())).isEqualTo("REVERSED");
        assertThat(invoiceStatus(invoice.id())).isEqualTo(InvoiceStatus.ISSUED.name());
        assertThat(amountPaid(invoice.id())).isEqualByComparingTo("0");
        assertThat(journalStatus(payment.journalEntryId())).isEqualTo(JournalStatus.REVERSED.name());
        assertThat(journalStatus(approved.reversalJournalEntryId())).isEqualTo(JournalStatus.POSTED.name());
        assertLedgerNetsToZero(payment.journalEntryId(), approved.reversalJournalEntryId());
    }

    @Test
    void aMultiBillReceiptWaitsForTheSecondApprovalAndThenIsReversed() {
        InvoiceDto first = issueInvoice("100");
        InvoiceDto second = issueInvoice("100");
        PaymentDto payment = receive(customerId, "150",
                List.of(allocation(first.id(), "100"), allocation(second.id(), "50")));
        assertThat(invoiceStatus(first.id())).isEqualTo("PAID");
        assertThat(invoiceStatus(second.id())).isEqualTo("PARTIALLY_PAID");

        PaymentReversalDto requested = as(projectManager, () -> service.request(receipt(payment)));
        assertThat(requested.billCount()).isEqualTo(2);
        assertThat(requested.needsSecondApproval()).isTrue();

        PaymentReversalDto once = as(financeManager, () -> service.approve(requested.id()));
        assertThat(once.status()).isEqualTo(PaymentReversalStatus.AWAITING_SECOND_APPROVAL);
        assertThat(once.firstApprovedBy()).isEqualTo(financeManager.getUser().getId());
        // Held: nothing has moved yet.
        assertThat(paymentStatus(payment.id())).isEqualTo("POSTED");
        assertThat(invoiceStatus(first.id())).isEqualTo("PAID");
        assertThat(journalStatus(payment.journalEntryId())).isEqualTo(JournalStatus.POSTED.name());
        // A retried first approval changes nothing.
        assertThat(as(financeManager, () -> service.approve(requested.id())).status())
                .isEqualTo(PaymentReversalStatus.AWAITING_SECOND_APPROVAL);

        PaymentReversalDto executed = as(director, () -> service.secondApprove(requested.id()));

        assertThat(executed.status()).isEqualTo(PaymentReversalStatus.APPROVED);
        assertThat(executed.decidedBy()).isEqualTo(director.getUser().getId());
        assertThat(paymentStatus(payment.id())).isEqualTo("REVERSED");
        assertThat(invoiceStatus(first.id())).isEqualTo(InvoiceStatus.ISSUED.name());
        assertThat(invoiceStatus(second.id())).isEqualTo(InvoiceStatus.ISSUED.name());
        assertThat(amountPaid(first.id())).isEqualByComparingTo("0");
        assertThat(amountPaid(second.id())).isEqualByComparingTo("0");
        assertLedgerNetsToZero(payment.journalEntryId(), executed.reversalJournalEntryId());
    }

    @Test
    void theSecondApprovalFollowsWhicheverRoleTheOrganizationGivesIt() {
        InvoiceDto first = issueInvoice("100");
        InvoiceDto second = issueInvoice("100");
        PaymentDto payment = receive(customerId, "200",
                List.of(allocation(first.id(), "100"), allocation(second.id(), "100")));
        UUID id = as(projectManager, () -> service.request(receipt(payment))).id();
        as(financeManager, () -> service.approve(id));

        // Neither a finance manager nor the head of accounts holds approve-multi-bill.
        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(secondFinanceManager, () -> service.secondApprove(id)));
        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(headOfAccounts, () -> service.secondApprove(id)));

        // The organization moves the second approval from the director to the head of accounts.
        inTx(() -> {
            em.find(AccessRole.class, multiBillRoleOwnerRoleId)
                    .grant(AccessPermission.of(AREA + ":" + PaymentReversalArea.APPROVE_MULTI_BILL), AccessScope.ALL);
            em.find(AccessRole.class, directorRoleId)
                    .revoke(AccessPermission.of(AREA + ":" + PaymentReversalArea.APPROVE_MULTI_BILL), AccessScope.ALL);
            return null;
        });
        accessChanged();

        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(director, () -> service.secondApprove(id)));
        PaymentReversalDto executed = as(headOfAccounts, () -> service.secondApprove(id));

        assertThat(executed.status()).isEqualTo(PaymentReversalStatus.APPROVED);
        assertThat(executed.decidedBy()).isEqualTo(headOfAccounts.getUser().getId());
        assertThat(paymentStatus(payment.id())).isEqualTo("REVERSED");
    }

    @Test
    void aRejectedRequestLeavesThePaymentUntouched() {
        InvoiceDto invoice = issueInvoice("100");
        PaymentDto payment = receive(invoice.id(), "100");
        UUID id = as(projectManager, () -> service.request(receipt(payment))).id();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.reject(id, "  ")));
        PaymentReversalDto rejected = as(financeManager, () -> service.reject(id, "The receipt is right"));

        assertThat(rejected.status()).isEqualTo(PaymentReversalStatus.REJECTED);
        assertThat(rejected.decisionNote()).isEqualTo("The receipt is right");
        assertThat(paymentStatus(payment.id())).isEqualTo("POSTED");
        assertThat(invoiceStatus(invoice.id())).isEqualTo("PAID");
        assertThat(amountPaid(invoice.id())).isEqualByComparingTo("100");
        assertThat(journalStatus(payment.journalEntryId())).isEqualTo(JournalStatus.POSTED.name());
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.approve(id)));
        // The refusal is final for that request, not for the payment.
        assertThat(as(projectManager, () -> service.request(receipt(payment))).status())
                .isEqualTo(PaymentReversalStatus.PENDING);
    }

    @Test
    void aPaymentCannotBeReversedTwice() {
        InvoiceDto invoice = issueInvoice("100");
        PaymentDto payment = receive(invoice.id(), "60");
        UUID id = as(projectManager, () -> service.request(receipt(payment))).id();

        // Only one open request at a time.
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.request(receipt(payment))))
                .withMessageContaining("already has reversal request");

        PaymentReversalDto executed = as(financeManager, () -> service.approve(id));
        // A retried approval returns the executed request and posts nothing more.
        PaymentReversalDto retried = as(financeManager, () -> service.approve(id));
        assertThat(retried.status()).isEqualTo(PaymentReversalStatus.APPROVED);
        assertThat(retried.reversalJournalEntryId()).isEqualTo(executed.reversalJournalEntryId());
        assertThat(reversalEntriesOf(payment.journalEntryId())).isEqualTo(1);

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(projectManager, () -> service.request(receipt(payment))))
                .withMessageContaining("already been reversed");
        assertThat(amountPaid(invoice.id())).isEqualByComparingTo("0");
    }

    @Test
    void theRequesterCannotApproveTheirOwnRequest() {
        InvoiceDto invoice = issueInvoice("100");
        PaymentDto payment = receive(invoice.id(), "100");
        UUID id = as(financeManager, () -> service.request(receipt(payment))).id();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.approve(id)))
                .withMessageContaining("so you cannot approve it");
        assertThat(paymentStatus(payment.id())).isEqualTo("POSTED");

        assertThat(as(secondFinanceManager, () -> service.approve(id)).status())
                .isEqualTo(PaymentReversalStatus.APPROVED);
    }

    @Test
    void breakGlassDoesNotLetTheRequesterApproveTheirOwnReversalAtEitherStage() {
        Long own = breakGlass.getUser().getId();
        // The break-glass grant is live: on any other document it would let this person approve their own.
        assertThat(as(breakGlass, () -> selfApproval.checkSelfApproval(ApprovalParty.ofUser(own),
                ApprovalParty.ofUser(own), "an invoice"))).isTrue();

        PaymentDto single = receive(issueInvoice("100").id(), "100");
        UUID oneBill = as(breakGlass, () -> service.request(receipt(single))).id();
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(breakGlass, () -> service.approve(oneBill)))
                .withMessageContaining("so you cannot approve it");

        InvoiceDto first = issueInvoice("100");
        InvoiceDto second = issueInvoice("100");
        PaymentDto multi = receive(customerId, "200",
                List.of(allocation(first.id(), "100"), allocation(second.id(), "100")));
        UUID severalBills = as(breakGlass, () -> service.request(receipt(multi))).id();
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(breakGlass, () -> service.approve(severalBills)))
                .withMessageContaining("so you cannot approve it");
        as(financeManager, () -> service.approve(severalBills));
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(breakGlass, () -> service.secondApprove(severalBills)))
                .withMessageContaining("cannot give its second approval");

        assertThat(paymentStatus(single.id())).isEqualTo("POSTED");
        assertThat(paymentStatus(multi.id())).isEqualTo("POSTED");
        assertThat(as(financeManager, () -> service.getById(severalBills)).status())
                .isEqualTo(PaymentReversalStatus.AWAITING_SECOND_APPROVAL);
    }

    @Test
    void anotherOrganizationCanNeitherRequestNorDecide() {
        InvoiceDto invoice = issueInvoice("100");
        PaymentDto payment = receive(invoice.id(), "100");
        UUID id = as(projectManager, () -> service.request(receipt(payment))).id();

        TenantContext.setCurrentOrgId(otherOrgId);
        try {
            assertThatExceptionOfType(ResourceNotFoundException.class)
                    .isThrownBy(() -> as(outsider, () -> service.request(receipt(payment))));
            assertThatExceptionOfType(ResourceNotFoundException.class)
                    .isThrownBy(() -> as(outsider, () -> service.approve(id)));
            assertThatExceptionOfType(ResourceNotFoundException.class)
                    .isThrownBy(() -> as(outsider, () -> service.getById(id)));
            assertThat(as(outsider, () -> service.list(0, 20, null, null, null)).getTotalElements()).isZero();
        } finally {
            TenantContext.setCurrentOrgId(orgId);
        }
        assertThat(paymentStatus(payment.id())).isEqualTo("POSTED");
        assertThat(as(financeManager, () -> service.getById(id)).status()).isEqualTo(PaymentReversalStatus.PENDING);
    }

    @Test
    void aReceiptWhoseJournalWasAlreadyReversedIsRefusedAtRequestAndAtApproval() {
        PaymentDto requestedFirst = receive(issueInvoice("100").id(), "100");
        UUID id = as(projectManager, () -> service.request(receipt(requestedFirst))).id();
        PaymentDto neverRequested = receive(issueInvoice("100").id(), "100");
        // The ledger side undone some other way, as the old manual route did, after the request.
        markJournalReversed(requestedFirst.journalEntryId());
        markJournalReversed(neverRequested.journalEntryId());

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(projectManager, () -> service.request(receipt(neverRequested))))
                .withMessageContaining("receipt journal entry");
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.approve(id)))
                .withMessageContaining("receipt journal entry");
        assertThat(paymentStatus(requestedFirst.id())).isEqualTo("POSTED");
        assertThat(reversalEntriesOf(requestedFirst.journalEntryId())).isZero();
    }

    @Test
    void reversingOneOfTwoReceiptsOnAnInvoiceLeavesTheOtherAndIgnoresAnAllocationOfNothing() {
        InvoiceDto shared = issueInvoice("100");
        InvoiceDto paidElsewhere = issueInvoice("100");
        PaymentDto first = receive(shared.id(), "40");
        receive(shared.id(), "60");
        receive(paidElsewhere.id(), "100");
        // An allocation stored as nothing, as one under half a paisa is rounded to: it moved no money.
        inTx(() -> em.createNativeQuery("INSERT INTO payment_allocations (id, payment_id, invoice_id, "
                        + "allocated_amount) VALUES (gen_random_uuid(), :payment, :invoice, 0)")
                .setParameter("payment", first.id()).setParameter("invoice", paidElsewhere.id())
                .executeUpdate());
        assertThat(invoiceStatus(shared.id())).isEqualTo("PAID");

        PaymentReversalDto requested = as(projectManager, () -> service.request(receipt(first)));
        assertThat(requested.billCount()).isEqualTo(1);
        assertThat(requested.needsSecondApproval()).isFalse();
        assertThat(as(financeManager, () -> service.approve(requested.id())).status())
                .isEqualTo(PaymentReversalStatus.APPROVED);

        assertThat(invoiceStatus(shared.id())).isEqualTo("PARTIALLY_PAID");
        assertThat(amountPaid(shared.id())).isEqualByComparingTo("60");
        assertThat(invoiceStatus(paidElsewhere.id())).isEqualTo("PAID");
        assertThat(amountPaid(paidElsewhere.id())).isEqualByComparingTo("100");
    }

    // ---------------------------------------------------------------------------------------
    // Construction payment vouchers
    // ---------------------------------------------------------------------------------------

    @Test
    void aProjectManagerWithoutReachOfTheVouchersProjectCannotRequestItsReversal() {
        UUID onB = voucher(projectB, ConstructionPaymentVoucherStatus.COMPLETED);
        UUID onA = voucher(projectA, ConstructionPaymentVoucherStatus.COMPLETED);

        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(siteManagerOfA, () -> service.request(voucherRequest(onB))));
        // Nor a customer receipt, which only a grant across the organization reaches.
        PaymentDto receipt = receive(issueInvoice("100").id(), "10");
        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(siteManagerOfA, () -> service.request(receipt(receipt))));
        // A list narrowed to project A shows none of the requests on B or on no project.
        as(projectManager, () -> service.request(voucherRequest(onB)));

        PaymentReversalDto onItsProject = as(siteManagerOfA, () -> service.request(voucherRequest(onA)));
        assertThat(onItsProject.projectId()).isEqualTo(projectA);
        assertThat(as(siteManagerOfA, () -> service.list(0, 20, null, null, null)).getContent())
                .extracting(PaymentReversalDto::id).containsExactly(onItsProject.id());

        PaymentReversalDto executed = as(financeManager, () -> service.approve(onItsProject.id()));
        assertThat(executed.status()).isEqualTo(PaymentReversalStatus.APPROVED);
        assertThat(executed.reversalJournalEntryId()).isNull();
        assertThat(voucherStatus(onA)).isEqualTo(ConstructionPaymentVoucherStatus.REVERSED.name());
        assertThat(voucherStatus(onB)).isEqualTo(ConstructionPaymentVoucherStatus.COMPLETED.name());
    }

    @Test
    void aVoucherChangedAfterTheRequestIsRefusedAtApproval() {
        UUID voucher = voucher(projectA, ConstructionPaymentVoucherStatus.COMPLETED);
        UUID id = as(siteManagerOfA, () -> service.request(voucherRequest(voucher))).id();
        // Moved to project B and raised after the request, by a path that does not hold for it.
        inTx(() -> em.createNativeQuery("UPDATE construction_payments SET project_id = :project, "
                        + "amount = 500000 WHERE id = :id")
                .setParameter("project", projectB).setParameter("id", voucher).executeUpdate());

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(financeManager, () -> service.approve(id)))
                .withMessageContaining("changed after")
                .withMessageContaining("its project")
                .withMessageContaining("its amount");
        assertThat(voucherStatus(voucher)).isEqualTo(ConstructionPaymentVoucherStatus.COMPLETED.name());
        assertThat(as(financeManager, () -> service.getById(id)).status()).isEqualTo(PaymentReversalStatus.PENDING);
    }

    @Test
    void theApprovalReadsTheVoucherAgainUnderItsLock() {
        UUID voucher = voucher(projectA, ConstructionPaymentVoucherStatus.COMPLETED);
        UUID id = as(projectManager, () -> service.request(voucherRequest(voucher))).id();

        when(userContext.getCurrentUserId()).thenReturn(financeManager.getUser().getId());
        assertThatExceptionOfType(InvalidRequestException.class).isThrownBy(() -> inTx(() -> {
            // This transaction holds the voucher as COMPLETED when the row changes underneath it.
            assertThat(voucherRepository.findById(voucher)).get()
                    .extracting(ConstructionPayment::getStatus).isEqualTo(ConstructionPaymentVoucherStatus.COMPLETED);
            em.createNativeQuery("UPDATE construction_payments SET status = 'PENDING' WHERE id = :id")
                    .setParameter("id", voucher).executeUpdate();
            return service.approve(id);
        })).withMessageContaining("is PENDING");
        assertThat(voucherStatus(voucher)).isEqualTo(ConstructionPaymentVoucherStatus.COMPLETED.name());
    }

    @Test
    void aVoucherThatWasNeverCompletedCannotBeReversed() {
        UUID pending = voucher(projectA, ConstructionPaymentVoucherStatus.PENDING);

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(projectManager, () -> service.request(voucherRequest(pending))))
                .withMessageContaining("Only a completed payment");
    }

    // ---------------------------------------------------------------------------------------
    // The bill a contractor bill payment pays
    // ---------------------------------------------------------------------------------------

    @Test
    void aContractBillReversalNamesItsBillAndTheOtherKindsNameNone() {
        UUID billPayment = UUID.randomUUID();
        UUID bill = UUID.randomUUID();
        PaymentReversalService withBills = serviceWith(new StubBillPayments(projectA, Map.of(billPayment, bill)));
        PaymentDto receipt = receive(issueInvoice("100").id(), "40");
        UUID voucher = voucher(projectA, ConstructionPaymentVoucherStatus.COMPLETED);

        PaymentReversalDto onBill = as(projectManager, () -> withBills.request(new RequestPaymentReversalRequest(
                PaymentReversalType.CONTRACT_BILL_PAYMENT, billPayment, "Paid against the wrong bill")));
        PaymentReversalDto onReceipt = as(projectManager, () -> withBills.request(receipt(receipt)));
        PaymentReversalDto onVoucher = as(projectManager, () -> withBills.request(voucherRequest(voucher)));

        assertThat(onBill.billId()).isEqualTo(bill);
        assertThat(onReceipt.billId()).isNull();
        assertThat(onVoucher.billId()).isNull();
        assertThat(as(financeManager, () -> withBills.getById(onBill.id())).billId()).isEqualTo(bill);
        assertThat(as(financeManager, () -> withBills.approve(onBill.id())).billId()).isEqualTo(bill);

        Map<UUID, UUID> listed = new java.util.HashMap<>();
        as(financeManager, () -> withBills.list(0, 20, null, null, null)).getContent()
                .forEach(row -> listed.put(row.id(), row.billId()));
        assertThat(listed).hasSize(3)
                .containsEntry(onBill.id(), bill)
                .containsEntry(onReceipt.id(), null)
                .containsEntry(onVoucher.id(), null);
    }

    @Test
    void withNoContractBillSourceNoRequestNamesABill() {
        PaymentDto receipt = receive(issueInvoice("100").id(), "40");
        PaymentReversalDto onReceipt = as(projectManager, () -> service.request(receipt(receipt)));

        assertThat(onReceipt.billId()).isNull();
        assertThat(as(financeManager, () -> service.list(0, 20, null, null, null)).getContent())
                .extracting(PaymentReversalDto::billId).containsOnlyNulls();
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /** The service with a contractor bill payment source added to the two real ones. */
    private PaymentReversalService serviceWith(ReversiblePaymentSource extra) {
        List<ReversiblePaymentSource> all = new ArrayList<>(sources);
        all.add(extra);
        return new PaymentReversalService(reversalRepository, new PaymentReversalMapperImpl(),
                all, tenantEntityHelper, userContext, selfApproval, accessGuard,
                new UserNameDirectory(userRepository));
    }

    /**
     * Contractor bill payments as the work-progress module answers for them, without the module:
     * every payment is settled on one project and pays the bill the map names.
     */
    private record StubBillPayments(Long projectId, Map<UUID, UUID> billOf) implements ReversiblePaymentSource {

        @Override
        public PaymentReversalType type() {
            return PaymentReversalType.CONTRACT_BILL_PAYMENT;
        }

        @Override
        public ReversiblePayment describe(UUID paymentId) {
            return new ReversiblePayment(type(), paymentId, "BILL-7", projectId, new BigDecimal("400.00"), 1, null);
        }

        @Override
        public ReversiblePayment lockAndDescribe(UUID paymentId) {
            return describe(paymentId);
        }

        @Override
        public Map<UUID, UUID> billIdsOf(Collection<UUID> paymentIds) {
            return paymentIds.stream().filter(billOf::containsKey)
                    .collect(Collectors.toMap(id -> id, billOf::get));
        }

        @Override
        public UUID reverse(UUID paymentId, String reason, Long actor) {
            return null;
        }
    }

    private AccessRole role(AccessFixtures fixtures, Organization org, String slug, String... actions) {
        AccessRole role = fixtures.newRole(org, slug + "-" + run);
        for (String action : actions) {
            role.grant(AccessPermission.of(AREA + ":" + action), AccessScope.ALL);
        }
        em.persist(role);
        return role;
    }

    private Employee person(AccessFixtures fixtures, Organization org, String name, AccessRole role, Long projectId) {
        Employee person = fixtures.employee(org, "payrev-" + name + "-" + run);
        fixtures.assign(org, person, role, projectId);
        return person;
    }

    private Account account(Organization org, String code, String name, AccountType type) {
        Account account = new Account();
        account.setCode(code);
        account.setName(name);
        account.setType(type);
        account.setActive(true);
        account.setOrganization(org);
        em.persist(account);
        return account;
    }

    private void accessChanged() {
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
    }

    /** Runs one step as this person, in its own committed transaction. */
    private <T> T as(Employee person, Supplier<T> work) {
        when(userContext.getCurrentUserId()).thenReturn(person.getUser().getId());
        return inTx(work);
    }

    private InvoiceDto issueInvoice(String amount) {
        InvoiceDto draft = inTx(() -> invoiceService.createDraft(new CreateInvoiceRequest(customerId,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null,
                List.of(new CreateInvoiceRequest.LineRequest("Work", new BigDecimal("1"),
                        new BigDecimal(amount), BigDecimal.ZERO, revenueId)))));
        return inTx(() -> invoiceService.issue(draft.id()));
    }

    private PaymentDto receive(UUID invoiceId, String amount) {
        return receive(customerId, amount, List.of(allocation(invoiceId, amount)));
    }

    private PaymentDto receive(UUID customer, String amount, List<RecordPaymentRequest.AllocationRequest> allocations) {
        return inTx(() -> paymentService.record(new RecordPaymentRequest(customer, LocalDate.of(2026, 12, 15),
                new BigDecimal(amount), bankAccountId, "UTR-" + run, null, allocations), null));
    }

    private static RecordPaymentRequest.AllocationRequest allocation(UUID invoiceId, String amount) {
        return new RecordPaymentRequest.AllocationRequest(invoiceId, new BigDecimal(amount));
    }

    private static RequestPaymentReversalRequest receipt(PaymentDto payment) {
        return new RequestPaymentReversalRequest(PaymentReversalType.CUSTOMER_RECEIPT, payment.id(),
                "Cheque returned unpaid");
    }

    private static RequestPaymentReversalRequest voucherRequest(UUID voucher) {
        return new RequestPaymentReversalRequest(PaymentReversalType.CONSTRUCTION_PAYMENT, voucher,
                "Paid to the wrong subcontractor");
    }

    private UUID voucher(Long projectId, ConstructionPaymentVoucherStatus status) {
        return inTx(() -> {
            ConstructionPayment voucher = new ConstructionPayment();
            voucher.setPaymentNumber("CP-" + UUID.randomUUID().toString().substring(0, 8));
            voucher.setType(ConstructionPaymentType.INVOICE);
            voucher.setStatus(status);
            voucher.setMethod(ConstructionPaymentMethod.BANK_TRANSFER);
            voucher.setProjectId(projectId);
            voucher.setAmount(new BigDecimal("2500.0000"));
            voucher.setPaymentDate(LocalDate.of(2026, 12, 20));
            voucher.setOrganization(em.getReference(Organization.class, orgId));
            em.persist(voucher);
            em.flush();
            return voucher.getId();
        });
    }

    /** Both entries together leave every account where it was: each account's debits equal its credits. */
    private void assertLedgerNetsToZero(UUID original, UUID reversal) {
        List<?> nets = inTx(() -> em.createNativeQuery("""
                        SELECT account_id, SUM(debit) - SUM(credit) FROM journal_entry_lines
                        WHERE journal_entry_id IN (:original, :reversal)
                        GROUP BY account_id""")
                .setParameter("original", original)
                .setParameter("reversal", reversal)
                .getResultList());
        assertThat(nets).hasSizeGreaterThanOrEqualTo(2);
        for (Object row : nets) {
            assertThat(new BigDecimal(((Object[]) row)[1].toString())).isEqualByComparingTo("0");
        }
    }

    private void markJournalReversed(UUID entry) {
        inTx(() -> em.createNativeQuery("UPDATE journal_entries SET status = 'REVERSED' WHERE id = :id")
                .setParameter("id", entry).executeUpdate());
    }

    private long reversalEntriesOf(UUID original) {
        Object count = inTx(() -> em.createNativeQuery(
                        "SELECT count(*) FROM journal_entries WHERE reverses_entry_id = :id")
                .setParameter("id", original).getSingleResult());
        return Long.parseLong(count.toString());
    }

    private String paymentStatus(UUID id) {
        return scalar("SELECT status FROM payments WHERE id = :id", id);
    }

    private String invoiceStatus(UUID id) {
        return scalar("SELECT status FROM invoices WHERE id = :id", id);
    }

    private String journalStatus(UUID id) {
        return scalar("SELECT status FROM journal_entries WHERE id = :id", id);
    }

    private String voucherStatus(UUID id) {
        return scalar("SELECT status FROM construction_payments WHERE id = :id", id);
    }

    private BigDecimal amountPaid(UUID id) {
        return new BigDecimal(scalar("SELECT amount_paid::STRING FROM invoices WHERE id = :id", id));
    }

    private String scalar(String sql, UUID id) {
        return inTx(() -> {
            Object value = em.createNativeQuery(sql).setParameter("id", id).getSingleResult();
            return value == null ? null : value.toString();
        });
    }

    private void exec(Long org, String sql) {
        var query = em.createNativeQuery(sql);
        if (sql.contains(":org")) {
            query.setParameter("org", org);
        }
        query.executeUpdate();
    }

    private <T> T inTx(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }
}
