package org.tornotron.echno_backend.finance.payment.service;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.exception.InvalidJournalException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.finance.bank.domain.CompanyBankAccount;
import org.tornotron.echno_backend.finance.invoice.InvoicePostingProperties;
import org.tornotron.echno_backend.finance.invoice.InvoiceStatus;
import org.tornotron.echno_backend.finance.invoice.domain.Invoice;
import org.tornotron.echno_backend.finance.payment.domain.PaymentStatus;
import org.tornotron.echno_backend.finance.payment.dtos.PaymentDto;
import org.tornotron.echno_backend.finance.payment.dtos.RecordPaymentRequest;
import org.tornotron.echno_backend.finance.payment.mapper.PaymentMapperImpl;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.domain.Customer;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapperImpl;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Integration tests for {@link PaymentService#record} against a real CockroachDB:
 * the cash-application path that settles receivables. These pin the rules that keep
 * cash and the ledger in step: allocations must equal the payment and never exceed an
 * invoice's balance, only open invoices of the paying customer accept it, the invoice
 * moves to PARTIALLY_PAID/PAID exactly, and the same idempotency key never double-posts.
 *
 * <p>Each {@code record} call runs in its own committed transaction: it takes a
 * pessimistic {@code SELECT ... FOR UPDATE} on the invoice and synchronously drives the
 * REQUIRES_NEW entry-number generator, which self-deadlocks if the lock is held open by
 * the never-committing test transaction. Committing releases it, so invoice state is then
 * read back with a committed native query rather than the test's persistence context.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PaymentService.class, PaymentMapperImpl.class, JournalPostingService.class,
        JournalEntryMapperImpl.class, DocumentNumberAllocator.class, TenantEntityHelper.class,
        InvoicePostingProperties.class, JpaAuditingConfig.class,
        org.tornotron.echno_backend.finance.posting.service.PostingAccountResolver.class,
        org.tornotron.echno_backend.finance.construction.ConstructionPostingProperties.class})
class PaymentServiceIT extends AbstractIntegrationTest {

    @Autowired
    private PaymentService service;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgId;
    /** A second organization, seeded only by the list tests that need one. */
    private Long otherOrgId;
    private UUID customerId;
    private UUID otherCustomerId;
    private UUID bankAccountId;
    private UUID inactiveBankAccountId;
    private UUID issuedInvoiceId;   // total 295, unpaid, ISSUED, belongs to customer
    private UUID draftInvoiceId;    // total 100, DRAFT (not open for payment)

    // Committed seed: the document number is drawn in its own transaction and the posting
    // looks up the AR account, so orgs/customers/accounts/invoices must be committed,
    // not held in the rolled-back test transaction.
    @BeforeEach
    void seed() {
        TenantContext.clear();
        inTx(() -> {
            Organization org = persistOrganization("Payment Org");
            Customer customer = persistCustomer(org, "CUST-1");
            Customer other = persistCustomer(org, "CUST-2");
            // AR control account looked up by code in InvoicePostingProperties (default 1200)
            Account ar = persistAccount(org, "1200", "Accounts Receivable");
            Account bankLedger = persistAccount(org, "1000", "Bank");
            CompanyBankAccount bank = persistBank(org, bankLedger, true);
            CompanyBankAccount inactiveBank = persistBank(org, bankLedger, false);
            Invoice issued = persistInvoice(org, customer, "INV-1", InvoiceStatus.ISSUED, bd("295"));
            Invoice draft = persistInvoice(org, customer, "INV-2", InvoiceStatus.DRAFT, bd("100"));

            entityManager.flush();
            orgId = org.getId();
            customerId = customer.getId();
            otherCustomerId = other.getId();
            bankAccountId = bank.getId();
            inactiveBankAccountId = inactiveBank.getId();
            issuedInvoiceId = issued.getId();
            draftInvoiceId = draft.getId();
            return null;
        });
        TenantContext.setCurrentOrgId(orgId);
    }

    @AfterEach
    void cleanup() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
        TenantContext.clear();
        if (orgId == null) {
            return;
        }
        for (Long org : otherOrgId == null ? List.of(orgId) : List.of(orgId, otherOrgId)) {
            inTx(() -> {
                exec(org, "DELETE FROM payment_allocations WHERE payment_id IN "
                        + "(SELECT id FROM payments WHERE organization_id = :org)");
                exec(org, "DELETE FROM payments WHERE organization_id = :org");
                exec(org, "DELETE FROM journal_entry_lines WHERE journal_entry_id IN "
                        + "(SELECT id FROM journal_entries WHERE organization_id = :org)");
                exec(org, "DELETE FROM journal_entries WHERE organization_id = :org");
                exec(org, "DELETE FROM invoices WHERE organization_id = :org");
                exec(org, "DELETE FROM company_bank_accounts WHERE organization_id = :org");
                exec(org, "DELETE FROM document_number_sequence WHERE organization_id = :org");
                exec(org, "DELETE FROM accounts WHERE organization_id = :org");
                exec(org, "DELETE FROM customers WHERE organization_id = :org");
                exec(org, "DELETE FROM organization WHERE id = :org");
                return null;
            });
        }
    }

    // --- Happy paths ------------------------------------------------------

    @Test
    void record_fullAllocation_settlesInvoiceAndPostsJournal() {
        PaymentDto dto = inTx(() -> service.record(request(bd("295"), alloc(issuedInvoiceId, "295")), null));

        assertThat(dto.paymentNumber()).startsWith("PAY");
        assertThat(dto.amount()).isEqualByComparingTo("295");
        assertThat(dto.journalEntryId()).isNotNull();
        assertThat(dto.allocations()).hasSize(1);

        assertThat(invoiceStatus(issuedInvoiceId)).isEqualTo(InvoiceStatus.PAID.name());
        assertThat(paidAmount(issuedInvoiceId)).isEqualByComparingTo("295");
    }

    @Test
    void record_partialAllocation_marksInvoicePartiallyPaid() {
        inTx(() -> service.record(request(bd("100"), alloc(issuedInvoiceId, "100")), null));

        assertThat(invoiceStatus(issuedInvoiceId)).isEqualTo(InvoiceStatus.PARTIALLY_PAID.name());
        assertThat(paidAmount(issuedInvoiceId)).isEqualByComparingTo("100");
    }

    // --- Allocation invariants -------------------------------------------

    @Test
    void record_allocationsNotEqualToAmount_isRejected() {
        assertThatExceptionOfType(InvalidJournalException.class).isThrownBy(() ->
                inTx(() -> service.record(request(bd("295"), alloc(issuedInvoiceId, "200")), null)));
    }

    @Test
    void record_allocationExceedsInvoiceBalance_isRejected() {
        assertThatExceptionOfType(InvalidJournalException.class).isThrownBy(() ->
                inTx(() -> service.record(request(bd("400"), alloc(issuedInvoiceId, "400")), null)));
    }

    // --- Invoice eligibility ---------------------------------------------

    @Test
    void record_againstNonOpenInvoice_isRejected() {
        assertThatExceptionOfType(InvalidJournalException.class).isThrownBy(() ->
                inTx(() -> service.record(request(bd("100"), alloc(draftInvoiceId, "100")), null)));
    }

    @Test
    void record_invoiceOfDifferentCustomer_isRejected() {
        assertThatExceptionOfType(InvalidJournalException.class).isThrownBy(() ->
                inTx(() -> service.record(new RecordPaymentRequest(otherCustomerId,
                        LocalDate.of(2026, 8, 15), bd("295"), bankAccountId, null, null,
                        alloc(issuedInvoiceId, "295")), null)));
    }

    // --- Bank account -----------------------------------------------------

    @Test
    void record_throughInactiveBankAccount_isRejected() {
        assertThatExceptionOfType(InvalidJournalException.class).isThrownBy(() ->
                inTx(() -> service.record(new RecordPaymentRequest(customerId,
                        LocalDate.of(2026, 8, 15), bd("295"), inactiveBankAccountId, null, null,
                        alloc(issuedInvoiceId, "295")), null)));
    }

    // --- Idempotency ------------------------------------------------------

    @Test
    void record_sameIdempotencyKey_returnsExistingPaymentWithoutDoublePosting() {
        PaymentDto first = inTx(() -> service.record(request(bd("100"), alloc(issuedInvoiceId, "100")), "key-1"));
        PaymentDto second = inTx(() -> service.record(request(bd("100"), alloc(issuedInvoiceId, "100")), "key-1"));

        assertThat(second.id()).isEqualTo(first.id());
        // The invoice was paid once (100), not twice.
        assertThat(paidAmount(issuedInvoiceId)).isEqualByComparingTo("100");
    }

    // --- Listing ----------------------------------------------------------

    @Test
    void list_isNewestPaymentDateFirstWithTheIdBreakingTiesAndPagesWithoutOverlap() {
        Listed seeded = seedForListing();

        List<PaymentDto> all = service.findAll(null, null, null, null, null, 0, 20).getContent();
        // The database orders UUIDs by their bytes, unsigned, which is the order of their hex text.
        // UUID.compareTo compares signed longs and disagrees whenever the leading bit is set.
        List<UUID> sameDay = List.of(seeded.splitAcrossTwo(), seeded.secondInvoiceOnly()).stream()
                .sorted(Comparator.comparing(UUID::toString).reversed()).toList();
        assertThat(all).extracting(PaymentDto::id).containsExactly(
                sameDay.get(0), sameDay.get(1), seeded.reversed(), seeded.otherCustomer());

        var first = service.findAll(null, null, null, null, null, 0, 2);
        var second = service.findAll(null, null, null, null, null, 1, 2);
        assertThat(first.getTotalElements()).isEqualTo(4);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(first.getContent()).extracting(PaymentDto::id).containsExactly(sameDay.get(0), sameDay.get(1));
        assertThat(second.getContent()).extracting(PaymentDto::id)
                .containsExactly(seeded.reversed(), seeded.otherCustomer());
    }

    @Test
    void list_eachFilterNarrowsTheResult() {
        Listed seeded = seedForListing();

        // A payment split across two invoices comes back once for either of them.
        assertThat(service.findAll(issuedInvoiceId, null, null, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id).containsExactly(seeded.splitAcrossTwo(), seeded.reversed());
        assertThat(service.findAll(seeded.secondInvoice(), null, null, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id)
                .containsExactlyInAnyOrder(seeded.splitAcrossTwo(), seeded.secondInvoiceOnly());
        assertThat(service.findAll(null, otherCustomerId, null, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id).containsExactly(seeded.otherCustomer());
        assertThat(service.findAll(null, null, PaymentStatus.REVERSED, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id).containsExactly(seeded.reversed());
        assertThat(service.findAll(null, null, PaymentStatus.POSTED, null, null, 0, 20).getTotalElements())
                .isEqualTo(3);
        // Both ends of the range are inclusive.
        assertThat(service.findAll(null, null, null, LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 19),
                0, 20).getContent()).extracting(PaymentDto::id).containsExactly(seeded.reversed());
        assertThat(service.findAll(null, null, null, LocalDate.of(2026, 8, 20), null, 0, 20).getTotalElements())
                .isEqualTo(2);
        assertThat(service.findAll(null, null, null, null, LocalDate.of(2026, 8, 5), 0, 20).getContent())
                .extracting(PaymentDto::id).containsExactly(seeded.otherCustomer());
        // Filters combine with AND.
        assertThat(service.findAll(issuedInvoiceId, customerId, PaymentStatus.POSTED, null, null, 0, 20)
                .getContent()).extracting(PaymentDto::id).containsExactly(seeded.splitAcrossTwo());
    }

    @Test
    void list_itemsCarryTheirAllocationsWithInvoiceNumbers() {
        Listed seeded = seedForListing();

        PaymentDto split = service.findAll(null, null, null, null, null, 0, 20).getContent().stream()
                .filter(p -> p.id().equals(seeded.splitAcrossTwo())).findFirst().orElseThrow();
        assertThat(split.customerName()).isEqualTo("Customer CUST-1");
        assertThat(split.allocations()).extracting(PaymentDto.AllocationDto::invoiceNumber)
                .containsExactlyInAnyOrder("INV-1", "INV-3");
    }

    @Test
    void list_aRangeEndingBeforeItStartsIsRefused() {
        assertThatExceptionOfType(InvalidRequestException.class).isThrownBy(() ->
                service.findAll(null, null, null, LocalDate.of(2026, 8, 31), LocalDate.of(2026, 8, 1), 0, 20));
    }

    @Test
    void list_showsOnlyTheCurrentOrganizationsPayments() {
        Listed seeded = seedForListing();
        UUID foreign = seedAnotherOrganizationWithOnePayment();

        TenantContext.setCurrentOrgId(orgId);
        assertThat(service.findAll(null, null, null, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id).hasSize(4).doesNotContain(foreign);

        TenantContext.setCurrentOrgId(otherOrgId);
        assertThat(service.findAll(null, null, null, null, null, 0, 20).getContent())
                .extracting(PaymentDto::id).containsExactly(foreign);
        // Another organization's invoice and customer ids find nothing here either.
        assertThat(service.findAll(issuedInvoiceId, null, null, null, null, 0, 20).getTotalElements()).isZero();
        assertThat(service.findAll(null, customerId, null, null, null, 0, 20).getTotalElements()).isZero();
        assertThat(seeded.reversed()).isNotEqualTo(foreign);
    }

    @Test
    void list_withNoOrganizationOnTheThreadIsEmpty() {
        seedForListing();
        TenantContext.clear();

        assertThat(service.findAll(null, null, null, null, null, 0, 20).getTotalElements()).isZero();
    }

    /** The payments the listing tests read, by role. */
    private record Listed(UUID reversed, UUID splitAcrossTwo, UUID secondInvoiceOnly, UUID otherCustomer,
                          UUID secondInvoice) {
    }

    /**
     * Four payments: one reversed on 10 Aug against INV-1, two on 20 Aug (one split across INV-1 and
     * INV-3, one on INV-3 alone), and one from the other customer on 5 Aug against INV-4.
     */
    private Listed seedForListing() {
        UUID secondInvoice = inTx(() -> {
            Organization org = entityManager.find(Organization.class, orgId);
            Customer customer = entityManager.find(Customer.class, customerId);
            return persistInvoice(org, customer, "INV-3", InvoiceStatus.ISSUED, bd("500")).getId();
        });
        UUID otherInvoice = inTx(() -> {
            Organization org = entityManager.find(Organization.class, orgId);
            Customer other = entityManager.find(Customer.class, otherCustomerId);
            return persistInvoice(org, other, "INV-4", InvoiceStatus.ISSUED, bd("300")).getId();
        });

        UUID reversed = pay(customerId, LocalDate.of(2026, 8, 10), "100", alloc(issuedInvoiceId, "100"));
        UUID split = pay(customerId, LocalDate.of(2026, 8, 20), "100", List.of(
                new RecordPaymentRequest.AllocationRequest(issuedInvoiceId, bd("50")),
                new RecordPaymentRequest.AllocationRequest(secondInvoice, bd("50"))));
        UUID secondOnly = pay(customerId, LocalDate.of(2026, 8, 20), "70", alloc(secondInvoice, "70"));
        UUID otherCustomer = pay(otherCustomerId, LocalDate.of(2026, 8, 5), "300", alloc(otherInvoice, "300"));
        inTx(() -> entityManager.createNativeQuery("UPDATE payments SET status = 'REVERSED' WHERE id = :id")
                .setParameter("id", reversed).executeUpdate());
        return new Listed(reversed, split, secondOnly, otherCustomer, secondInvoice);
    }

    private UUID seedAnotherOrganizationWithOnePayment() {
        UUID[] ids = inTx(() -> {
            Organization org = persistOrganization("Payment Other Org");
            Customer customer = persistCustomer(org, "CUST-9");
            persistAccount(org, "1200", "Accounts Receivable");
            CompanyBankAccount bank = persistBank(org, persistAccount(org, "1000", "Bank"), true);
            Invoice invoice = persistInvoice(org, customer, "INV-9", InvoiceStatus.ISSUED, bd("80"));
            entityManager.flush();
            otherOrgId = org.getId();
            return new UUID[]{customer.getId(), bank.getId(), invoice.getId()};
        });
        TenantContext.setCurrentOrgId(otherOrgId);
        try {
            return inTx(() -> service.record(new RecordPaymentRequest(ids[0], LocalDate.of(2026, 8, 25),
                    bd("80"), ids[1], null, null, alloc(ids[2], "80")), null)).id();
        } finally {
            TenantContext.setCurrentOrgId(orgId);
        }
    }

    private UUID pay(UUID customer, LocalDate date, String amount,
                     List<RecordPaymentRequest.AllocationRequest> allocations) {
        return inTx(() -> service.record(new RecordPaymentRequest(customer, date, bd(amount), bankAccountId,
                null, null, allocations), null)).id();
    }

    // --- Helpers ----------------------------------------------------------

    private RecordPaymentRequest request(BigDecimal amount, List<RecordPaymentRequest.AllocationRequest> allocations) {
        return new RecordPaymentRequest(customerId, LocalDate.of(2026, 8, 15), amount,
                bankAccountId, "UTR123", null, allocations);
    }

    private List<RecordPaymentRequest.AllocationRequest> alloc(UUID invoiceId, String amount) {
        return List.of(new RecordPaymentRequest.AllocationRequest(invoiceId, new BigDecimal(amount)));
    }

    private String invoiceStatus(UUID id) {
        return (String) inTx(() -> entityManager
                .createNativeQuery("SELECT status FROM invoices WHERE id = :id")
                .setParameter("id", id).getSingleResult());
    }

    private BigDecimal paidAmount(UUID id) {
        Object value = inTx(() -> entityManager
                .createNativeQuery("SELECT amount_paid FROM invoices WHERE id = :id")
                .setParameter("id", id).getSingleResult());
        return new BigDecimal(value.toString());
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

    private Customer persistCustomer(Organization org, String code) {
        Customer customer = new Customer();
        customer.setCode(code);
        customer.setName("Customer " + code);
        customer.setActive(true);
        customer.setOrganization(org);
        entityManager.persist(customer);
        return customer;
    }

    private Account persistAccount(Organization org, String code, String name) {
        Account account = new Account();
        account.setCode(code);
        account.setName(name);
        account.setType(AccountType.ASSET);
        account.setActive(true);
        account.setOrganization(org);
        entityManager.persist(account);
        return account;
    }

    private CompanyBankAccount persistBank(Organization org, Account ledger, boolean active) {
        CompanyBankAccount bank = new CompanyBankAccount();
        bank.setBankName("Test Bank");
        bank.setAccountNumber("00011122233");
        bank.setAccountHolderName("Echno");
        bank.setLedgerAccount(ledger);
        bank.setActive(active);
        bank.setOrganization(org);
        entityManager.persist(bank);
        return bank;
    }

    private Invoice persistInvoice(Organization org, Customer customer, String number,
                                   InvoiceStatus status, BigDecimal total) {
        Invoice inv = new Invoice();
        inv.setInvoiceNumber(number);
        inv.setCustomer(customer);
        inv.setInvoiceDate(LocalDate.of(2026, 8, 1));
        inv.setDueDate(LocalDate.of(2026, 8, 31));
        inv.setStatus(status);
        inv.setSubtotal(total);
        inv.setTaxTotal(BigDecimal.ZERO);
        inv.setTotal(total);
        inv.setAmountPaid(BigDecimal.ZERO);
        inv.setOrganization(org);
        entityManager.persist(inv);
        return inv;
    }

    private void exec(Long org, String sql) {
        entityManager.createNativeQuery(sql).setParameter("org", org).executeUpdate();
    }

    // Runs work in a committed REQUIRES_NEW transaction so its writes and pessimistic
    // locks commit independently of the rolled-back test transaction.
    private <T> T inTx(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
