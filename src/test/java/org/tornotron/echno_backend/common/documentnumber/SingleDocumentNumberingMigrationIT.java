package org.tornotron.echno_backend.common.documentnumber;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changeset 151 against a real CockroachDB. The statements are read out of the changelog file,
 * so what is tested is the migration itself: every counter starts above both the highest number
 * already in its table and the old counter, a counter the application has already advanced is
 * not moved back, a rerun changes nothing, no document number is altered, and the rollback hands
 * the counters back to {@code document_sequence} without lowering any.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SingleDocumentNumberingMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/151-single-document-numbering.xml";
    private static final String CHANGESET = "151-seed-single-document-numbering";
    private static final String RESEED = "151-reseed-document-number-counters";

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long first;
    private long second;

    private static List<String> statements(boolean rollback) throws Exception {
        return statements(CHANGESET, rollback);
    }

    private static List<String> statements(String changeSetId, boolean rollback) throws Exception {
        try (InputStream in = SingleDocumentNumberingMigrationIT.class.getClassLoader().getResourceAsStream(CHANGELOG)) {
            assertThat(in).as("changelog %s is on the classpath", CHANGELOG).isNotNull();
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList changeSets = document.getElementsByTagName("changeSet");
            for (int i = 0; i < changeSets.getLength(); i++) {
                Element changeSet = (Element) changeSets.item(i);
                if (!changeSetId.equals(changeSet.getAttribute("id"))) {
                    continue;
                }
                Node parent = changeSet;
                if (rollback) {
                    parent = changeSet.getElementsByTagName("rollback").item(0);
                    assertThat(parent).as("changeset %s documents a rollback", changeSetId).isNotNull();
                }
                List<String> statements = new ArrayList<>();
                NodeList children = parent.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child.getNodeType() == Node.ELEMENT_NODE && "sql".equals(child.getNodeName())) {
                        statements.add(child.getTextContent().trim().replaceAll(";\\s*$", ""));
                    }
                }
                assertThat(statements).isNotEmpty();
                return statements;
            }
        }
        throw new AssertionError("No changeset " + changeSetId + " in " + CHANGELOG);
    }

    private void run(boolean rollback) throws Exception {
        run(statements(rollback));
    }

    private void run(List<String> statements) {
        entityManager.flush();
        for (String statement : statements) {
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

    private void legacyCounter(long org, String docType, int fiscalYear, long nextValue) {
        execute("INSERT INTO document_sequence (organization_id, doc_type, fiscal_year, next_value) VALUES ("
                + org + ", '" + docType + "', " + fiscalYear + ", " + nextValue + ")");
    }

    private Long counter(long org, String type, int year) {
        List<?> rows = entityManager.createNativeQuery("SELECT last_allocated FROM document_number_sequence "
                + "WHERE organization_id = " + org + " AND document_type = '" + type + "' AND sequence_year = "
                + year).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).longValue();
    }

    private Long legacyNextValue(long org, String docType, int year) {
        List<?> rows = entityManager.createNativeQuery("SELECT next_value FROM document_sequence "
                + "WHERE organization_id = " + org + " AND doc_type = '" + docType + "' AND fiscal_year = "
                + year).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).longValue();
    }

    /** Every document number these organizations hold, keyed by table and row id. */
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
        first = organization("numbering-first@example.test");
        second = organization("numbering-second@example.test");

        // Fiscal 2026 for the first organization: the table's highest is 9, the old counter is
        // ahead of it at 14 (numbers drawn and rolled back). The sequences carry digits 8 and 9
        // after leading zeros throughout, which CockroachDB rejects or misreads if it parses
        // them as octal.
        expense(first, "EXP-2026-000003");
        expense(first, "EXP-2026-000009");
        legacyCounter(first, "EXP", 2026, 15);
        // Fiscal 2027: the application already advanced the new counter past the table.
        expense(first, "EXP-2027-000002");
        execute("INSERT INTO document_number_sequence (organization_id, document_type, sequence_year, "
                + "last_allocated) VALUES (" + first + ", 'EXPENSE', 2027, 50)");
        // A number in another shape can never be issued by the allocator, so it does not count.
        expense(first, "EXP-MANUAL-99");
        // Receipts: the table is ahead of the old counter.
        receipt(first, "RCP-2027-000008");
        legacyCounter(first, "RCP", 2027, 3);

        // The second organization has its own counters.
        expense(second, "EXP-2027-000010");
        expense(second, "EXP-2027-000019");
        // An old counter with no rows behind it still holds its place.
        legacyCounter(second, "INSP", 2027, 4);
        // A counter that never issued anything, and one for a family this changeset does not own.
        legacyCounter(second, "NCR", 2027, 1);
        legacyCounter(second, "XYZ", 2027, 40);
    }

    @Test
    void eachCounterStartsAboveBothTheTableAndTheOldCounter() throws Exception {
        run(false);

        assertThat(counter(first, "EXPENSE", 2026)).isEqualTo(14L);
        assertThat(counter(first, "EXPENSE", 2027)).isEqualTo(50L);
        assertThat(counter(first, "RECEIPT", 2027)).isEqualTo(8L);
        assertThat(counter(second, "EXPENSE", 2027)).isEqualTo(19L);
        assertThat(counter(second, "INSPECTION", 2027)).isEqualTo(3L);
        assertThat(counter(second, "NCR", 2027)).isNull();
        Number others = (Number) entityManager.createNativeQuery("SELECT count(*) FROM document_number_sequence "
                + "WHERE organization_id = " + second + " AND document_type NOT IN ('EXPENSE', 'INSPECTION')")
                .getSingleResult();
        assertThat(others.longValue()).isZero();
    }

    @Test
    void noDocumentNumberIsAltered() throws Exception {
        Map<String, String> before = numbers();

        run(false);

        assertThat(numbers()).isEqualTo(before);
        assertThat(before).hasSize(7);
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        run(false);
        run(false);

        assertThat(counter(first, "EXPENSE", 2026)).isEqualTo(14L);
        assertThat(counter(first, "EXPENSE", 2027)).isEqualTo(50L);
        assertThat(counter(first, "RECEIPT", 2027)).isEqualTo(8L);
        assertThat(counter(second, "INSPECTION", 2027)).isEqualTo(3L);
    }

    /**
     * Where the first version of 151 ran, it read 000010 as octal 8, so a counter can sit below
     * the highest number in its table. The reseed raises it to the table's highest, leaves a
     * higher counter alone, and alters no document number.
     */
    @Test
    void theReseedRaisesACounterSeededTooLowAndLowersNone() throws Exception {
        execute("INSERT INTO document_number_sequence (organization_id, document_type, sequence_year, "
                + "last_allocated) VALUES (" + second + ", 'EXPENSE', 2027, 8)");
        Map<String, String> before = numbers();

        run(statements(RESEED, false));

        assertThat(counter(second, "EXPENSE", 2027)).isEqualTo(19L);
        assertThat(counter(first, "EXPENSE", 2027)).isEqualTo(50L);
        assertThat(counter(first, "RECEIPT", 2027)).isEqualTo(8L);
        assertThat(numbers()).isEqualTo(before);
    }

    @Test
    void theFirstNumberAfterTheUpgradeFollowsTheSeededCounter() throws Exception {
        run(false);
        DocumentNumberAllocator allocator = new DocumentNumberAllocator(jdbcTemplate, transactionManager);
        // 15 January 2026 is in fiscal 2025-26, labelled 2026.
        allocator.setSiteClock(Clock.fixed(Instant.parse("2026-01-15T06:00:00Z"), ZoneId.of("Asia/Kolkata")));

        assertThat(allocator.allocate(DocumentNumberType.EXPENSE, first)).isEqualTo("EXP-2026-000015");
        assertThat(allocator.allocate(DocumentNumberType.RECEIPT, first)).isEqualTo("RCP-2026-000001");
        assertThat(allocator.allocate(DocumentNumberType.EXPENSE, second)).isEqualTo("EXP-2026-000001");
    }

    @Test
    void rollbackHandsTheCountersBackWithoutLoweringAny() throws Exception {
        run(false);

        run(true);

        // Raised to one past what the new counter issued, or kept where it was if already higher.
        assertThat(legacyNextValue(first, "EXP", 2026)).isEqualTo(15L);
        assertThat(legacyNextValue(first, "EXP", 2027)).isEqualTo(51L);
        assertThat(legacyNextValue(first, "RCP", 2027)).isEqualTo(9L);
        assertThat(legacyNextValue(second, "EXP", 2027)).isEqualTo(20L);
        assertThat(legacyNextValue(second, "INSP", 2027)).isEqualTo(4L);
        assertThat(legacyNextValue(second, "XYZ", 2027)).isEqualTo(40L);
        assertThat(counter(first, "EXPENSE", 2026)).isNull();
        assertThat(counter(first, "EXPENSE", 2027)).isNull();
        assertThat(counter(second, "INSPECTION", 2027)).isNull();
    }
}
