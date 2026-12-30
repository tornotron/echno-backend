package org.tornotron.echno_backend.common.documentnumber;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.finance.invoice.repositories.InvoiceRepository;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changeset 160 against a real CockroachDB, statements read out of the changelog file: each running
 * counter continues from the highest number already issued for its organization and type in any
 * year, from the old per-year counters and from the document tables alike, so no sequence is ever
 * issued twice. A counter already ahead is left alone, a rerun changes nothing, no document number
 * is altered. Numbers already in the current shapes count too, which is what makes a rollback and a
 * second deploy safe, and the rollback hands the counters back to the per-year counters the previous
 * image reads.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DocumentNumberFormatMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/160-document-number-format.xml";
    private static final String SEED = "160-seed-document-counter";

    /**
     * Families added after changeset 160, which is frozen: they have a reconcile statement and no
     * seed statement, since their first number was drawn after the counter table existed.
     */
    private static final Set<DocumentNumberType> ADDED_AFTER_SEED = EnumSet.of(DocumentNumberType.LINKED_RECEIVABLE);
    private static final int SEEDED_TYPES = DocumentNumberType.values().length - ADDED_AFTER_SEED.size();

    @Autowired
    private InvoiceRepository invoiceRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long first;
    private long second;

    static List<String> statements(boolean rollback) throws Exception {
        try (InputStream in = DocumentNumberFormatMigrationIT.class.getClassLoader().getResourceAsStream(CHANGELOG)) {
            assertThat(in).as("changelog %s is on the classpath", CHANGELOG).isNotNull();
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList changeSets = document.getElementsByTagName("changeSet");
            for (int i = 0; i < changeSets.getLength(); i++) {
                Element changeSet = (Element) changeSets.item(i);
                if (!SEED.equals(changeSet.getAttribute("id"))) {
                    continue;
                }
                Node parent = rollback ? changeSet.getElementsByTagName("rollback").item(0) : changeSet;
                assertThat(parent).isNotNull();
                List<String> statements = new ArrayList<>();
                NodeList children = parent.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child.getNodeType() == Node.ELEMENT_NODE && "sql".equals(child.getNodeName())) {
                        statements.add(child.getTextContent().trim().replaceAll(";\\s*$", ""));
                    }
                }
                if (rollback) {
                    assertThat(statements).hasSize(2);
                    return statements;
                }
                assertThat(statements).hasSize(1 + SEEDED_TYPES);
                return statements;
            }
        }
        throw new AssertionError("No changeset " + SEED + " in " + CHANGELOG);
    }

    private void run(boolean rollback) throws Exception {
        entityManager.flush();
        for (String statement : statements(rollback)) {
            entityManager.createNativeQuery(statement).executeUpdate();
        }
        entityManager.flush();
        entityManager.clear();
    }

    private long organization(String email) {
        return ((Number) entityManager.createNativeQuery("INSERT INTO organization (organization_name, "
                + "organization_address, organization_email, organization_phone) VALUES ('Numbering Co', "
                + "'Chennai', '" + email + "', '0000000000') RETURNING id").getSingleResult()).longValue();
    }

    private void execute(String sql) {
        entityManager.createNativeQuery(sql).executeUpdate();
    }

    private void expense(long org, String number) {
        execute("INSERT INTO expenses (organization_id, expense_number) VALUES (" + org + ", '" + number + "')");
    }

    private void receipt(long org, String number) {
        execute("INSERT INTO receipts (organization_id, receipt_number) VALUES (" + org + ", '" + number + "')");
    }

    private void yearCounter(long org, String type, int year, long lastAllocated) {
        execute("INSERT INTO document_number_sequence (organization_id, document_type, sequence_year, "
                + "last_allocated) VALUES (" + org + ", '" + type + "', " + year + ", " + lastAllocated + ")");
    }

    private Long counter(long org, String type) {
        List<?> rows = entityManager.createNativeQuery("SELECT last_allocated FROM document_counter "
                + "WHERE organization_id = " + org + " AND document_type = '" + type + "'").getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).longValue();
    }

    private Map<String, String> numbers() {
        Map<String, String> numbers = new LinkedHashMap<>();
        String orgs = first + ", " + second;
        for (Object row : entityManager.createNativeQuery("SELECT 'expenses:' || id::STRING, expense_number "
                + "FROM expenses WHERE organization_id IN (" + orgs + ") ORDER BY id").getResultList()) {
            Object[] cells = (Object[]) row;
            numbers.put((String) cells[0], (String) cells[1]);
        }
        for (Object row : entityManager.createNativeQuery("SELECT 'receipts:' || id::STRING, receipt_number "
                + "FROM receipts WHERE organization_id IN (" + orgs + ") ORDER BY id").getResultList()) {
            Object[] cells = (Object[]) row;
            numbers.put((String) cells[0], (String) cells[1]);
        }
        return numbers;
    }

    @BeforeEach
    void data() {
        first = organization("format-first@example.test");
        second = organization("format-second@example.test");

        // Expenses: per-year counters at 14 (2026) and 50 (2027), and a restored 2025 row at 60
        // above both. The running counter takes the highest of all of them.
        yearCounter(first, "EXPENSE", 2026, 14);
        yearCounter(first, "EXPENSE", 2027, 50);
        expense(first, "EXP-2025-000060");
        expense(first, "EXP-2027-000008");
        // A number in another shape was never issued by the allocator, so it does not count.
        expense(first, "EXP-MANUAL-99");
        // Receipts: the old counter (2026) is ahead of the table (2027).
        yearCounter(first, "RECEIPT", 2026, 18);
        receipt(first, "RCP-2027-000009");

        // The second organization: table rows only, with 8 and 9 after leading zeros, which
        // CockroachDB rejects or misreads if it parses them as octal.
        receipt(second, "RCP-2027-000008");
        receipt(second, "RCP-2027-000019");
        // A running counter the application already advanced is not moved back.
        yearCounter(second, "EXPENSE", 2027, 3);
        execute("INSERT INTO document_counter (organization_id, document_type, last_allocated) VALUES ("
                + second + ", 'EXPENSE', 500)");
    }

    @Test
    void eachCounterContinuesFromTheHighestNumberAlreadyIssued_inAnyYear() throws Exception {
        run(false);

        assertThat(counter(first, "EXPENSE")).isEqualTo(60L);
        assertThat(counter(first, "RECEIPT")).isEqualTo(18L);
        assertThat(counter(second, "RECEIPT")).isEqualTo(19L);
        assertThat(counter(second, "EXPENSE")).isEqualTo(500L);
        assertThat(counter(second, "INVOICE")).isNull();
    }

    @Test
    void noDocumentNumberIsAltered() throws Exception {
        Map<String, String> before = numbers();

        run(false);

        assertThat(numbers()).isEqualTo(before).hasSize(6);
    }

    @Test
    void aRerunChangesNothing() throws Exception {
        run(false);
        run(false);

        assertThat(counter(first, "EXPENSE")).isEqualTo(60L);
        assertThat(counter(second, "RECEIPT")).isEqualTo(19L);
        assertThat(counter(second, "EXPENSE")).isEqualTo(500L);
    }

    @Test
    void theFirstNumberAfterTheUpgradeContinuesTheSequenceInTheNewShape() throws Exception {
        run(false);
        DocumentNumberAllocator allocator = new DocumentNumberAllocator(jdbcTemplate, transactionManager);
        LocalDate date = LocalDate.of(2027, 1, 15);

        // An organization from before prefixes numbers under the default its name gives, stored on
        // its first number. The two organizations share a name, so the second gets the next default.
        assertThat(allocator.allocate(DocumentNumberType.EXPENSE, first, date)).isEqualTo("NUM-EXP-0061/2027");
        assertThat(allocator.allocate(DocumentNumberType.RECEIPT, first, date)).isEqualTo("NUM-RCP-0019/2027");
        String secondReceipt = allocator.allocate(DocumentNumberType.RECEIPT, second, date);
        String secondPrefix = prefix(second);
        assertThat(secondPrefix).isNotEqualTo("NUM").matches("[A-Z0-9]{2,5}");
        assertThat(secondReceipt).isEqualTo(secondPrefix + "-RCP-0020/2027");
        assertThat(allocator.allocate(DocumentNumberType.INVOICE, second, date)).isEqualTo(secondPrefix + "/0001/2027");
        assertThat(prefix(first)).isEqualTo("NUM");
    }

    @Test
    void numbersAlreadyInTheCurrentShapesCount() throws Exception {
        expense(first, "NUM-EXP-0071/2027");
        expense(first, "NUM-EXP-0072/03/2027");
        invoice(first, "NUM/0040/2027");
        invoice(first, "NUM/0041/27");
        constructionInvoice(first, "NUM/C0033/2027", "SALES");
        constructionInvoice(first, "NUM-PB-0012/2027", "PURCHASE");
        constructionInvoice(first, "NUM-EB-0007/2027", "EXPENSE");

        run(false);

        assertThat(counter(first, "EXPENSE")).isEqualTo(72L);
        assertThat(counter(first, "INVOICE")).isEqualTo(41L);
        assertThat(counter(first, "CONSTRUCTION_INVOICE")).isEqualTo(33L);
        assertThat(counter(first, "CONSTRUCTION_PURCHASE_BILL")).isEqualTo(12L);
        assertThat(counter(first, "CONSTRUCTION_EXPENSE_BILL")).isEqualTo(7L);
    }

    @Test
    void earlierConstructionInvoiceNumbersSeedEachSeries() throws Exception {
        constructionInvoice(first, "CINV-2027-000005", "PURCHASE");
        constructionInvoice(first, "CINV-2027-000009", "EXPENSE");
        constructionInvoice(first, "CINV-2027-000011", "SALES");
        constructionInvoice(first, "CINV-2027-000004", "SERVICE");

        run(false);

        // The outward series continues above every earlier CINV number; each bill series above its own.
        assertThat(counter(first, "CONSTRUCTION_INVOICE")).isEqualTo(11L);
        assertThat(counter(first, "CONSTRUCTION_PURCHASE_BILL")).isEqualTo(5L);
        assertThat(counter(first, "CONSTRUCTION_EXPENSE_BILL")).isEqualTo(9L);
    }

    /**
     * The start-up reconcile repeats the seed, so every per-table statement of changeset 160 (which is
     * frozen) must still be among the reconcile's. The one that reads {@code document_number_sequence}
     * may be dropped from the reconcile when that table goes; nothing else may.
     */
    @Test
    void theStartupReconcileRepeatsEverySeedStatementThatReadsTheTables() throws Exception {
        List<String> reconcile = DocumentCounterSources.statements().stream()
                .map(statement -> squeeze(statement.trim().replaceAll(";\\s*$", ""))).toList();
        List<String> perTable = statements(false).stream()
                .map(DocumentNumberFormatMigrationIT::squeeze)
                .filter(statement -> !statement.contains("FROM document_number_sequence"))
                .toList();

        assertThat(perTable).hasSize(SEEDED_TYPES);
        assertThat(reconcile).containsAll(perTable);
    }

    /** The reconcile itself, against the same rows: it reaches what the seed reaches. */
    @Test
    void theStartupReconcileRaisesTheCountersAsTheSeedDoes() throws Exception {
        expense(first, "NUM-EXP-0071/2027");
        constructionInvoice(first, "NUM-PB-0012/2027", "PURCHASE");
        entityManager.flush();
        // Inline, in the test's transaction, so it sees the rows above; in the application each
        // statement gets a transaction of its own.
        TransactionRetryTemplate inline = Mockito.mock(TransactionRetryTemplate.class);
        Mockito.when(inline.execute(ArgumentMatchers.anyString(), ArgumentMatchers.<Supplier<Object>>any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
        DocumentCounterReconcile reconcile = new DocumentCounterReconcile(jdbcTemplate, inline);

        assertThat(reconcile.run()).isZero();

        assertThat(counter(first, "EXPENSE")).isEqualTo(71L);
        assertThat(counter(first, "RECEIPT")).isEqualTo(18L);
        assertThat(counter(second, "RECEIPT")).isEqualTo(19L);
        assertThat(counter(second, "EXPENSE")).isEqualTo(500L);
        assertThat(counter(first, "CONSTRUCTION_PURCHASE_BILL")).isEqualTo(12L);
    }

    /**
     * Receivable records raised from construction invoices have a series of their own. The reconcile
     * raises its counter, and neither counter reads the other's numbers.
     */
    @Test
    void theStartupReconcileRaisesTheLinkedReceivableCounterApartFromTheInvoiceCounter() {
        invoice(first, "NUM/0003/2027");
        invoice(first, "NUM-AR-0007/2027");
        invoice(first, "NUM-AR-0008/03/2027");
        entityManager.flush();
        TransactionRetryTemplate inline = Mockito.mock(TransactionRetryTemplate.class);
        Mockito.when(inline.execute(ArgumentMatchers.anyString(), ArgumentMatchers.<Supplier<Object>>any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());

        assertThat(new DocumentCounterReconcile(jdbcTemplate, inline).run()).isZero();

        assertThat(counter(first, "LINKED_RECEIVABLE")).isEqualTo(8L);
        assertThat(counter(first, "INVOICE")).isEqualTo(3L);
    }

    /**
     * The invoice floor reads the GST and earlier shapes only, which includes receivable records
     * numbered in the invoice series before their own series existed, so none of those numbers is
     * issued again. The receivable-record floor reads its own shape only.
     */
    @Test
    void theInvoiceFloorIgnoresTheReceivableRecordShape_andTheirFloorReadsOnlyIt() {
        invoice(first, "NUM/0040/2027");
        invoice(first, "INV-2026-000052");
        invoice(first, "NUM-AR-0090/2027");
        invoice(first, "NUM-AR-0091/03/2027");
        invoice(second, "NUM-AR-0500/2027");
        entityManager.flush();

        assertThat(invoiceRepository.findHighestInvoiceSequence(first)).isEqualTo(52L);
        assertThat(invoiceRepository.findHighestLinkedReceivableSequence(first)).isEqualTo(91L);
        assertThat(invoiceRepository.findHighestLinkedReceivableSequence(second)).isEqualTo(500L);
    }

    @Test
    void rollbackHandsTheCountersBackToThePreviousScheme() throws Exception {
        run(false);
        int label = fiscalLabel();

        run(true);

        assertThat(counter(first, "EXPENSE")).isNull();
        assertThat(counter(second, "EXPENSE")).isNull();
        assertThat(yearCounterOf(first, "EXPENSE", label)).isGreaterThanOrEqualTo(60L);
        assertThat(yearCounterOf(second, "EXPENSE", label)).isGreaterThanOrEqualTo(500L);
        assertThat(yearCounterOf(second, "RECEIPT", label)).isGreaterThanOrEqualTo(19L);
        // The year after as well, for a previous image that starts once the year has turned.
        assertThat(yearCounterOf(first, "EXPENSE", label + 1)).isGreaterThanOrEqualTo(60L);
        assertThat(yearCounterOf(second, "RECEIPT", label + 1)).isGreaterThanOrEqualTo(19L);
    }

    @Test
    void rollbackFoldsTheBillSeriesBackIntoTheConstructionInvoiceCounter() throws Exception {
        constructionInvoice(first, "NUM-PB-0030/2027", "PURCHASE");
        constructionInvoice(first, "NUM-EB-0010/2027", "EXPENSE");
        run(false);

        run(true);

        assertThat(yearCounterOf(first, "CONSTRUCTION_INVOICE", fiscalLabel())).isEqualTo(30L);
    }

    /**
     * The review's case: numbers issued in the new shape, a rollback, the upgrade run again, and the
     * next number. It must not repeat one already issued, whether or not the previous image issued
     * anything in between.
     */
    @Test
    void aRollbackAndASecondDeployNeverReissueANumber() throws Exception {
        run(false);
        DocumentNumberAllocator allocator = new DocumentNumberAllocator(jdbcTemplate, transactionManager);
        LocalDate date = LocalDate.of(2027, 1, 15);
        expense(first, allocator.allocate(DocumentNumberType.EXPENSE, first, date));
        expense(first, allocator.allocate(DocumentNumberType.EXPENSE, first, date));
        entityManager.flush();

        run(true);
        // The previous image draws its next number from the per-year counter.
        int label = fiscalLabel();
        long previousImage = yearCounterOf(first, "EXPENSE", label) + 1;
        execute("UPDATE document_number_sequence SET last_allocated = " + previousImage
                + " WHERE organization_id = " + first + " AND document_type = 'EXPENSE' AND sequence_year = " + label);
        expense(first, "EXP-" + label + "-" + String.format("%06d", previousImage));
        // Drop the per-year counters, so only the numbers in the table carry the history: the second
        // deploy must still see the ones issued in the new shape.
        execute("DELETE FROM document_number_sequence WHERE organization_id = " + first);

        run(false);

        String next = allocator.allocate(DocumentNumberType.EXPENSE, first, date);
        assertThat(next).isEqualTo("NUM-EXP-0064/2027");
        assertThat(numbers().values()).doesNotContain(next);
    }

    private void constructionInvoice(long org, String number, String type) {
        execute("INSERT INTO construction_invoices (organization_id, invoice_number, type, project_id, "
                + "issue_date, due_date) VALUES (" + org + ", '" + number + "', '" + type
                + "', 1, DATE '2027-01-15', DATE '2027-02-15')");
    }

    private void invoice(long org, String number) {
        execute("WITH customer AS (INSERT INTO customers (organization_id, code, name) VALUES (" + org + ", '"
                + number + "', 'Customer') RETURNING id) "
                + "INSERT INTO invoices (organization_id, invoice_number, customer_id, invoice_date, due_date) "
                + "SELECT " + org + ", '" + number + "', id, DATE '2027-01-15', DATE '2027-02-15' FROM customer");
    }

    private String prefix(long org) {
        return jdbcTemplate.queryForObject("SELECT document_number_prefix FROM organization WHERE id = ?",
                String.class, org);
    }

    private Long yearCounterOf(long org, String type, int year) {
        List<?> rows = entityManager.createNativeQuery("SELECT last_allocated FROM document_number_sequence "
                + "WHERE organization_id = " + org + " AND document_type = '" + type + "' AND sequence_year = "
                + year).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).longValue();
    }

    /** The fiscal-year label the previous image prints today, on the site clock. */
    private static int fiscalLabel() {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        return today.getMonthValue() >= 4 ? today.getYear() + 1 : today.getYear();
    }

    private static String squeeze(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
