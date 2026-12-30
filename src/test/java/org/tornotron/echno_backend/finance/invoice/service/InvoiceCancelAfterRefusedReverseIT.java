package org.tornotron.echno_backend.finance.invoice.service;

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
import org.springframework.context.annotation.Import;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.exception.InvalidJournalException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.finance.bank.domain.CompanyBankAccount;
import org.tornotron.echno_backend.finance.construction.ConstructionPostingProperties;
import org.tornotron.echno_backend.finance.invoice.InvoicePostingProperties;
import org.tornotron.echno_backend.finance.invoice.InvoiceStatus;
import org.tornotron.echno_backend.finance.invoice.dtos.CreateInvoiceRequest;
import org.tornotron.echno_backend.finance.invoice.dtos.InvoiceDto;
import org.tornotron.echno_backend.finance.invoice.mapper.InvoiceMapperImpl;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.ledger.JournalStatus;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.domain.Customer;
import org.tornotron.echno_backend.finance.ledger.dtos.ReverseJournalRequest;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapperImpl;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.finance.payment.dtos.PaymentDto;
import org.tornotron.echno_backend.finance.payment.dtos.RecordPaymentRequest;
import org.tornotron.echno_backend.finance.payment.mapper.PaymentMapperImpl;
import org.tornotron.echno_backend.finance.payment.service.PaymentService;
import org.tornotron.echno_backend.finance.posting.service.PostingAccountResolver;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Pins the #1114 path end to end: a standalone reverse of a regular AR invoice's journal is
 * refused and changes nothing, so cancelling the invoice through {@link InvoiceService#cancel}
 * afterwards behaves exactly as if the reverse had never been tried.
 *
 * <p>Without a payment the cancel reverses the journal and marks the invoice CANCELLED. With a
 * payment applied the cancel is refused by the payment guard, and the invoice, its journal and
 * the payment's journal all stay as they were; the payment's journal cannot be reversed on its
 * own either; a payment is corrected through a payment reversal.
 *
 * <p>Every service call runs in its own committed transaction, as in {@code PaymentServiceIT}:
 * payment recording takes a pessimistic lock on the invoice and drives the REQUIRES_NEW entry
 * number generator, which would self-deadlock against a lock held by the test transaction.
 * State is therefore read back with committed native queries.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionRetryTemplate.class, TransactionalWorkRunner.class, SimpleMeterRegistry.class,
        InvoiceService.class, InvoiceMapperImpl.class, PaymentService.class, PaymentMapperImpl.class,
        JournalPostingService.class, JournalEntryMapperImpl.class, DocumentNumberAllocator.class,
        TenantEntityHelper.class, InvoicePostingProperties.class, JpaAuditingConfig.class,
        PostingAccountResolver.class, ConstructionPostingProperties.class})
class InvoiceCancelAfterRefusedReverseIT extends AbstractIntegrationTest {

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private JournalPostingService postingService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgId;
    private UUID customerId;
    private UUID revenueId;
    private UUID bankAccountId;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        inTx(() -> {
            Organization org = persistOrganization("Cancel Org");
            Customer customer = persistCustomer(org);
            // AR control account found by its default code in InvoicePostingProperties (1200).
            persistAccount(org, "1200", "Accounts Receivable", AccountType.ASSET);
            Account bankLedger = persistAccount(org, "1000", "Bank", AccountType.ASSET);
            Account revenue = persistAccount(org, "4000", "Revenue", AccountType.INCOME);
            CompanyBankAccount bank = persistBank(org, bankLedger);
            entityManager.flush();
            orgId = org.getId();
            customerId = customer.getId();
            revenueId = revenue.getId();
            bankAccountId = bank.getId();
            return null;
        });
        TenantContext.setCurrentOrgId(orgId);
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
        if (orgId == null) {
            return;
        }
        inTx(() -> {
            exec("DELETE FROM payment_allocations WHERE payment_id IN "
                    + "(SELECT id FROM payments WHERE organization_id = :org)");
            exec("DELETE FROM payments WHERE organization_id = :org");
            exec("DELETE FROM journal_entry_lines WHERE journal_entry_id IN "
                    + "(SELECT id FROM journal_entries WHERE organization_id = :org)");
            exec("DELETE FROM journal_entries WHERE organization_id = :org");
            exec("DELETE FROM invoice_lines WHERE invoice_id IN "
                    + "(SELECT id FROM invoices WHERE organization_id = :org)");
            exec("DELETE FROM invoices WHERE organization_id = :org");
            exec("DELETE FROM company_bank_accounts WHERE organization_id = :org");
            exec("DELETE FROM document_number_sequence WHERE organization_id = :org");
            exec("DELETE FROM accounts WHERE organization_id = :org");
            exec("DELETE FROM customers WHERE organization_id = :org");
            exec("DELETE FROM organization WHERE id = :org");
            return null;
        });
    }

    @Test
    void cancel_afterARefusedStandaloneReverse_withoutPayment_reversesTheJournalAndCancels() {
        InvoiceDto issued = issueInvoice();
        UUID journalId = issued.journalEntryId();

        assertThatExceptionOfType(InvalidJournalException.class)
                .isThrownBy(() -> inTx(() -> postingService.reverse(journalId, new ReverseJournalRequest("oops"))))
                .withMessageContaining("cancel that INVOICE instead");
        assertThat(journalStatus(journalId)).isEqualTo(JournalStatus.POSTED.name());
        assertThat(invoiceStatus(issued.id())).isEqualTo(InvoiceStatus.ISSUED.name());

        InvoiceDto cancelled = inTx(() -> invoiceService.cancel(issued.id(), "Raised in error"));

        assertThat(cancelled.status()).isEqualTo(InvoiceStatus.CANCELLED);
        assertThat(cancelled.reversalJournalEntryId()).isNotNull();
        assertThat(invoiceStatus(issued.id())).isEqualTo(InvoiceStatus.CANCELLED.name());
        assertThat(journalStatus(journalId)).isEqualTo(JournalStatus.REVERSED.name());
        assertThat(reversedBy(journalId)).isEqualTo(cancelled.reversalJournalEntryId());
        assertThat(journalStatus(cancelled.reversalJournalEntryId())).isEqualTo(JournalStatus.POSTED.name());
    }

    @Test
    void cancel_afterARefusedStandaloneReverse_withPaymentApplied_isRefusedAndChangesNothing() {
        InvoiceDto issued = issueInvoice();
        UUID journalId = issued.journalEntryId();
        PaymentDto payment = inTx(() -> paymentService.record(new RecordPaymentRequest(customerId,
                LocalDate.of(2026, 8, 15), new BigDecimal("40"), bankAccountId, "UTR1", null,
                List.of(new RecordPaymentRequest.AllocationRequest(issued.id(), new BigDecimal("40")))), null));

        assertThatExceptionOfType(InvalidJournalException.class)
                .isThrownBy(() -> inTx(() -> postingService.reverse(journalId, new ReverseJournalRequest("oops"))))
                .withMessageContaining("cancel that INVOICE instead");
        // The payment's own journal is not a way round the guard either: a payment is corrected by
        // a payment reversal, which takes it off the invoice too.
        assertThatExceptionOfType(InvalidJournalException.class)
                .isThrownBy(() -> inTx(() -> postingService.reverse(payment.journalEntryId(),
                        new ReverseJournalRequest("wrong receipt"))))
                .withMessageContaining("Request a payment reversal");

        assertThatExceptionOfType(InvalidJournalException.class)
                .isThrownBy(() -> inTx(() -> invoiceService.cancel(issued.id(), "Raised in error")))
                .withMessageContaining("has payments applied");

        assertThat(invoiceStatus(issued.id())).isEqualTo(InvoiceStatus.PARTIALLY_PAID.name());
        assertThat(amountPaid(issued.id())).isEqualByComparingTo("40");
        assertThat(journalStatus(journalId)).isEqualTo(JournalStatus.POSTED.name());
        assertThat(reversedBy(journalId)).isNull();
        assertThat(journalStatus(payment.journalEntryId())).isEqualTo(JournalStatus.POSTED.name());
        assertThat(reversedBy(payment.journalEntryId())).isNull();
    }

    // --- Helpers ----------------------------------------------------------

    private InvoiceDto issueInvoice() {
        InvoiceDto draft = inTx(() -> invoiceService.createDraft(new CreateInvoiceRequest(customerId,
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31), null,
                List.of(new CreateInvoiceRequest.LineRequest("Work", new BigDecimal("1"),
                        new BigDecimal("100"), BigDecimal.ZERO, revenueId)))));
        InvoiceDto issued = inTx(() -> invoiceService.issue(draft.id()));
        assertThat(issued.journalEntryId()).isNotNull();
        return issued;
    }

    private String invoiceStatus(UUID id) {
        return (String) inTx(() -> entityManager
                .createNativeQuery("SELECT status FROM invoices WHERE id = :id")
                .setParameter("id", id).getSingleResult());
    }

    private BigDecimal amountPaid(UUID id) {
        Object value = inTx(() -> entityManager
                .createNativeQuery("SELECT amount_paid FROM invoices WHERE id = :id")
                .setParameter("id", id).getSingleResult());
        return new BigDecimal(value.toString());
    }

    private String journalStatus(UUID id) {
        return (String) inTx(() -> entityManager
                .createNativeQuery("SELECT status FROM journal_entries WHERE id = :id")
                .setParameter("id", id).getSingleResult());
    }

    private UUID reversedBy(UUID id) {
        Object value = inTx(() -> entityManager
                .createNativeQuery("SELECT reversed_by_entry_id FROM journal_entries WHERE id = :id")
                .setParameter("id", id).getSingleResult());
        return value == null ? null : UUID.fromString(value.toString());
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

    private Customer persistCustomer(Organization org) {
        Customer customer = new Customer();
        customer.setCode("CUST-1");
        customer.setName("Customer CUST-1");
        customer.setActive(true);
        customer.setOrganization(org);
        entityManager.persist(customer);
        return customer;
    }

    private Account persistAccount(Organization org, String code, String name, AccountType type) {
        Account account = new Account();
        account.setCode(code);
        account.setName(name);
        account.setType(type);
        account.setActive(true);
        account.setOrganization(org);
        entityManager.persist(account);
        return account;
    }

    private CompanyBankAccount persistBank(Organization org, Account ledger) {
        CompanyBankAccount bank = new CompanyBankAccount();
        bank.setBankName("Test Bank");
        bank.setAccountNumber("00011122233");
        bank.setAccountHolderName("Echno");
        bank.setLedgerAccount(ledger);
        bank.setActive(true);
        bank.setOrganization(org);
        entityManager.persist(bank);
        return bank;
    }

    private void exec(String sql) {
        entityManager.createNativeQuery(sql).setParameter("org", orgId).executeUpdate();
    }

    private <T> T inTx(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }
}
