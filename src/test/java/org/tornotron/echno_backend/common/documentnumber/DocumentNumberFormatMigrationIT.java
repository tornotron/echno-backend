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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changeset 160 against a real CockroachDB, statements read out of the changelog file: each running
 * counter continues from the highest number already issued for its organization and type in any
 * year, from the old per-year counters and from the document tables alike, so no sequence is ever
 * issued twice. A counter already ahead is left alone, a rerun changes nothing, no document number
 * is altered, and the rollback empties the new counters.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DocumentNumberFormatMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/160-document-number-format.xml";
    private static final String SEED = "160-seed-document-counter";

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long first;
    private long second;

    private static List<String> statements(boolean rollback) throws Exception {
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
                if (rollback) {
                    statements.add(parent.getTextContent().trim().replaceAll(";\\s*$", ""));
                    return statements;
                }
                NodeList children = parent.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child.getNodeType() == Node.ELEMENT_NODE && "sql".equals(child.getNodeName())) {
                        statements.add(child.getTextContent().trim().replaceAll(";\\s*$", ""));
                    }
                }
                assertThat(statements).hasSize(1 + DocumentNumberType.values().length);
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

        // An organization from before prefixes numbers under the default its name gives.
        assertThat(allocator.allocate(DocumentNumberType.EXPENSE, first, date)).isEqualTo("NUM-EXP-0061/2027");
        assertThat(allocator.allocate(DocumentNumberType.RECEIPT, first, date)).isEqualTo("NUM-RCP-0019/2027");
        assertThat(allocator.allocate(DocumentNumberType.RECEIPT, second, date)).isEqualTo("NUM-RCP-0020/2027");
        assertThat(allocator.allocate(DocumentNumberType.INVOICE, second, date)).isEqualTo("NUM/0001/2027");
    }

    @Test
    void rollbackEmptiesTheRunningCounters() throws Exception {
        run(false);

        run(true);

        assertThat(counter(first, "EXPENSE")).isNull();
        assertThat(counter(second, "EXPENSE")).isNull();
    }
}
