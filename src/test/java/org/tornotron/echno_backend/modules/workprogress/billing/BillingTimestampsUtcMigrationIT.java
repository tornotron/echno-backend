package org.tornotron.echno_backend.modules.workprogress.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.annotation.DirtiesContext;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

/**
 * The work-progress-006 changeset moves billing audit timestamps from site wall time to UTC.
 *
 * <p>Each test builds the four tables, reduced to the columns the changeset touches, in a fresh
 * database inside the shared CockroachDB container, plants rows the way the old code wrote them,
 * and runs the real changeset file over them. The shared schema cannot be used: the changeset has
 * already run there.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BillingTimestampsUtcMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGESET = "db/changelog/modules/work-progress/006-billing-timestamps-to-utc.xml";
    private static final String MIGRATION_DB = "billing_utc_006";

    @Autowired private DataSource dataSource;

    @AfterEach
    void dropMigrationDatabase() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + MIGRATION_DB + " CASCADE");
        }
    }

    @Test
    void siteTimesBecomeUtcOnceNullsStayAndRollbackRestoresThem() throws Exception {
        try (Connection conn = freshDatabase()) {
            plantOldRows(conn);

            Liquibase liquibase = changeset(conn, "Asia/Kolkata");
            liquibase.update(new Contexts(), new LabelExpression());

            // 01:30 on the 19th at the sites is 20:00 on the 18th in UTC.
            assertThat(row(conn, "SELECT submitted_at, verified_at, certified_at, approved_at FROM contract_bill WHERE id = 1"))
                    .containsExactly(at("2026-09-18T20:00"), at("2026-09-18T21:00"), at("2026-09-18T22:00"),
                            at("2026-09-18T23:00"));
            assertThat(row(conn, "SELECT submitted_at, verified_at, certified_at, approved_at FROM contract_bill WHERE id = 2"))
                    .as("a draft's stamps stay empty, a submitted one's moves")
                    .containsExactly(at("2026-10-05T05:28:08"), null, null, null);
            assertThat(row(conn, "SELECT submitted_at, verified_at, certified_at, approved_at FROM contract_bill WHERE id = 3"))
                    .containsExactly(null, null, null, null);
            assertThat(row(conn, "SELECT requested_at, authorized_at, settled_at FROM contract_bill_payment WHERE id = 1"))
                    .containsExactly(at("2026-11-09T06:30"), at("2026-11-09T07:30"), null);
            assertThat(row(conn, "SELECT set_at FROM project_payment_authorizer WHERE id = 1"))
                    .containsExactly(at("2026-12-24T13:26:34.933761"));
            assertThat(row(conn, "SELECT changed_at FROM project_payment_authorizer_change WHERE id = 1"))
                    .containsExactly(at("2026-12-31T18:45"));
            assertThat(row(conn, "SELECT created_at FROM contract_bill WHERE id = 1"))
                    .as("created_at was UTC already and is not touched").containsExactly(at("2026-09-18T19:55"));

            // Run again: Liquibase has the changeset recorded, so nothing shifts twice.
            changeset(conn, "Asia/Kolkata").update(new Contexts(), new LabelExpression());
            assertThat(row(conn, "SELECT submitted_at FROM contract_bill WHERE id = 1"))
                    .containsExactly(at("2026-09-18T20:00"));

            changeset(conn, "Asia/Kolkata").rollback(1, (String) null);
            assertThat(row(conn, "SELECT submitted_at, verified_at, certified_at, approved_at FROM contract_bill WHERE id = 1"))
                    .containsExactly(at("2026-09-19T01:30"), at("2026-09-19T02:30"), at("2026-09-19T03:30"),
                            at("2026-09-19T04:30"));
            assertThat(row(conn, "SELECT changed_at FROM project_payment_authorizer_change WHERE id = 1"))
                    .containsExactly(at("2027-01-01T00:15"));
        }
    }

    @Test
    void theConfiguredZoneIsTheOneConvertedFrom() throws Exception {
        try (Connection conn = freshDatabase()) {
            plantOldRows(conn);
            changeset(conn, "Asia/Dubai").update(new Contexts(), new LabelExpression());
            assertThat(row(conn, "SELECT submitted_at FROM contract_bill WHERE id = 1"))
                    .as("Dubai is four hours ahead of UTC").containsExactly(at("2026-09-18T21:30"));
        }
    }

    private Connection freshDatabase() throws Exception {
        String url;
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + MIGRATION_DB);
            url = c.getMetaData().getURL().replaceFirst("/[A-Za-z_]+(\\?|$)", "/" + MIGRATION_DB + "$1");
        }
        Connection conn = DriverManager.getConnection(url, "root", "");
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE contract_bill (id INT PRIMARY KEY, submitted_at TIMESTAMP, verified_at TIMESTAMP, "
                    + "certified_at TIMESTAMP, approved_at TIMESTAMP, created_at TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE contract_bill_payment (id INT PRIMARY KEY, requested_at TIMESTAMP NOT NULL, "
                    + "authorized_at TIMESTAMP, settled_at TIMESTAMP)");
            s.execute("CREATE TABLE project_payment_authorizer (id INT PRIMARY KEY, set_at TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE project_payment_authorizer_change (id INT PRIMARY KEY, changed_at TIMESTAMP NOT NULL)");
        }
        return conn;
    }

    /** Rows as the old code wrote them: site wall time (Asia/Kolkata) in the audit columns. */
    private static void plantOldRows(Connection conn) throws Exception {
        try (Statement s = conn.createStatement()) {
            s.execute("INSERT INTO contract_bill VALUES "
                    + "(1, '2026-09-19 01:30', '2026-09-19 02:30', '2026-09-19 03:30', '2026-09-19 04:30', '2026-09-18 19:55'), "
                    + "(2, '2026-10-05 10:58:08', NULL, NULL, NULL, '2026-10-05 05:12:17'), "
                    + "(3, NULL, NULL, NULL, NULL, '2026-11-09 11:31:06')");
            s.execute("INSERT INTO contract_bill_payment VALUES (1, '2026-11-09 12:00', '2026-11-09 13:00', NULL)");
            s.execute("INSERT INTO project_payment_authorizer VALUES (1, '2026-12-24 18:56:34.933761')");
            // Fifteen minutes past midnight on New Year's Day at the sites is still 31 December in UTC.
            s.execute("INSERT INTO project_payment_authorizer_change VALUES (1, '2027-01-01 00:15')");
        }
    }

    private static Liquibase changeset(Connection conn, String zone) throws Exception {
        Liquibase liquibase = new Liquibase(CHANGESET, new ClassLoaderResourceAccessor(), new JdbcConnection(conn));
        liquibase.setChangeLogParameter("workProgressZone", zone);
        return liquibase;
    }

    private static List<LocalDateTime> row(Connection conn, String sql) throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            List<LocalDateTime> values = new ArrayList<>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                values.add(rs.getObject(i, LocalDateTime.class));
            }
            return values;
        }
    }

    private static LocalDateTime at(String iso) {
        return LocalDateTime.parse(iso);
    }
}
