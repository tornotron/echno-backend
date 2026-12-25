package org.tornotron.echno_backend.leave;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changeset 148 against a real CockroachDB. The statements are read out of the changelog file, so
 * the predicate tested is the migration's own: Maternity and Paternity policies with no limit get
 * a zero limit, and every other row, including a limit an administrator entered, is left alone.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class EntitlementLeaveNoCarryMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/148-entitlement-leave-no-carry.xml";
    private static final String CHANGESET = "148-entitlement-leave-no-carry";

    @PersistenceContext
    private EntityManager entityManager;

    private long orgId;

    private static List<String> statements() throws Exception {
        try (InputStream in = EntitlementLeaveNoCarryMigrationIT.class.getClassLoader().getResourceAsStream(CHANGELOG)) {
            assertThat(in).as("changelog %s is on the classpath", CHANGELOG).isNotNull();
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList changeSets = document.getElementsByTagName("changeSet");
            for (int i = 0; i < changeSets.getLength(); i++) {
                Element changeSet = (Element) changeSets.item(i);
                if (!CHANGESET.equals(changeSet.getAttribute("id"))) {
                    continue;
                }
                List<String> statements = new ArrayList<>();
                NodeList children = changeSet.getChildNodes();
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
        throw new AssertionError("No changeset " + CHANGESET + " in " + CHANGELOG);
    }

    private long insert(String sql) {
        return ((Number) entityManager.createNativeQuery(sql + " RETURNING id").getSingleResult()).longValue();
    }

    @BeforeEach
    void organization() {
        orgId = insert("INSERT INTO organization (organization_name, organization_address, "
                + "organization_email, organization_phone) VALUES ('Carry Co', 'Chennai', "
                + "'carry@example.com', '0000000000')");
    }

    private long policy(String code, String name, String carryLimit) {
        return insert("INSERT INTO leave_policy (organization_id, leave_type_code, leave_type_name, "
                + "annual_quota, carry_forward_limit, created_at, updated_at) VALUES (" + orgId + ", '"
                + code + "', '" + name + "', 10, " + carryLimit + ", CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
    }

    private Object limitOf(long policyId) {
        return entityManager.createNativeQuery(
                "SELECT carry_forward_limit FROM leave_policy WHERE id = " + policyId).getSingleResult();
    }

    private void run() throws Exception {
        for (String statement : statements()) {
            entityManager.createNativeQuery(statement).executeUpdate();
        }
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void maternityAndPaternityWithNoLimitStopCarrying() throws Exception {
        long maternity = policy("ML", "Maternity Leave", "NULL");
        long paternity = policy("PL", "Paternity Leave", "NULL");
        entityManager.flush();

        run();

        assertThat(((Number) limitOf(maternity)).doubleValue()).isZero();
        assertThat(((Number) limitOf(paternity)).doubleValue()).isZero();
    }

    @Test
    void aLimitAnAdministratorEnteredIsLeftAlone() throws Exception {
        long maternity = policy("ML", "Maternity Leave", "30");
        long paternity = policy("PL", "Paternity Leave", "2.5");
        entityManager.flush();

        run();

        assertThat(((Number) limitOf(maternity)).doubleValue()).isEqualTo(30.0);
        assertThat(((Number) limitOf(paternity)).doubleValue()).isEqualTo(2.5);
    }

    @Test
    void otherLeaveTypesAreNotTouched() throws Exception {
        long sick = policy("SL", "Sick Leave", "NULL");
        long earned = policy("EL", "Earned Leave", "NULL");
        long ownMaternity = policy("MAT", "Maternity Leave", "NULL");
        entityManager.flush();

        run();

        assertThat(limitOf(sick)).isNull();
        assertThat(limitOf(earned)).isNull();
        // Keyed on the code like the seeder; a type an organization declared under its own code
        // is its own configuration.
        assertThat(limitOf(ownMaternity)).isNull();
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        long maternity = policy("ML", "Maternity Leave", "NULL");
        entityManager.flush();
        run();
        entityManager.createNativeQuery("UPDATE leave_policy SET carry_forward_limit = 4 WHERE id = " + maternity)
                .executeUpdate();
        entityManager.flush();

        run();

        assertThat(((Number) limitOf(maternity)).doubleValue()).isEqualTo(4.0);
    }
}
