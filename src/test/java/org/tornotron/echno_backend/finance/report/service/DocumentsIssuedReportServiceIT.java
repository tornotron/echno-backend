package org.tornotron.echno_backend.finance.report.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.TenantIdMissingException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.Series;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.SeriesRow;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The GST documents-issued summary against a real CockroachDB: it reads only the caller's
 * organization, only documents dated in the range, counts cancelled and draft invoices within the
 * total, gives every number shape its own row, leaves purchase and expense bills out, and returns
 * no rows for a range with nothing in it.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(DocumentsIssuedReportService.class)
class DocumentsIssuedReportServiceIT extends AbstractIntegrationTest {

    private static final LocalDate JAN_1 = LocalDate.of(2027, 1, 1);
    private static final LocalDate JAN_31 = LocalDate.of(2027, 1, 31);

    @Autowired
    private DocumentsIssuedReportService service;

    @PersistenceContext
    private EntityManager entityManager;

    private long mine;
    private long theirs;

    @BeforeEach
    void organizations() {
        TenantContext.clear();
        mine = organization("mine@numbering.test");
        theirs = organization("theirs@numbering.test");
        TenantContext.setCurrentOrgId(mine);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void countsTheInvoiceSeriesInTheRangeWithItsCancelledOnes() {
        invoice(mine, "SCH/0001/2027", "2027-01-03", "ISSUED");
        invoice(mine, "SCH/0002/2027", "2027-01-10", "CANCELLED");
        invoice(mine, "SCH/0003/2027", "2027-01-20", "PAID");
        invoice(mine, "SCH/0004/2027", "2027-01-31", "DRAFT");

        DocumentsIssuedReport report = service.documentsIssued(JAN_1, JAN_31);

        assertThat(report.fromDate()).isEqualTo(JAN_1);
        assertThat(report.toDate()).isEqualTo(JAN_31);
        assertThat(report.rows()).singleElement().satisfies(row -> {
            assertThat(row.series()).isEqualTo(Series.INVOICE);
            assertThat(row.numberShape()).isEqualTo("SCH/NNNN/YYYY");
            assertThat(row.firstNumber()).isEqualTo("SCH/0001/2027");
            assertThat(row.lastNumber()).isEqualTo("SCH/0004/2027");
            assertThat(row.totalIssued()).isEqualTo(4);
            assertThat(row.cancelledCount()).isEqualTo(1);
            assertThat(row.draftCount()).isEqualTo(1);
            assertThat(row.netIssued()).isEqualTo(3);
        });
    }

    @Test
    void readsOnlyTheCallersOrganization() {
        invoice(mine, "SCH/0001/2027", "2027-01-05", "ISSUED");
        invoice(theirs, "OTH/0001/2027", "2027-01-05", "ISSUED");
        invoice(theirs, "OTH/0002/2027", "2027-01-06", "CANCELLED");
        constructionInvoice(theirs, "OTH/C0001/2027", "SALES", "2027-01-05", "APPROVED");

        DocumentsIssuedReport report = service.documentsIssued(JAN_1, JAN_31);

        assertThat(report.rows()).singleElement().satisfies(row -> {
            assertThat(row.firstNumber()).isEqualTo("SCH/0001/2027");
            assertThat(row.totalIssued()).isEqualTo(1);
            assertThat(row.cancelledCount()).isZero();
        });
    }

    @Test
    void takesOnlyDocumentsDatedInTheRangeBothEndsIncluded() {
        invoice(mine, "SCH/0001/2026", "2026-12-31", "ISSUED");
        invoice(mine, "SCH/0002/2027", "2027-01-01", "ISSUED");
        invoice(mine, "SCH/0003/2027", "2027-01-31", "ISSUED");
        invoice(mine, "SCH/0004/2027", "2027-02-01", "ISSUED");

        SeriesRow row = service.documentsIssued(JAN_1, JAN_31).rows().get(0);

        assertThat(row.firstNumber()).isEqualTo("SCH/0002/2027");
        assertThat(row.lastNumber()).isEqualTo("SCH/0003/2027");
        assertThat(row.totalIssued()).isEqualTo(2);
    }

    @Test
    void anEmptyRangeHasNoRows() {
        invoice(mine, "SCH/0001/2027", "2027-03-01", "ISSUED");

        assertThat(service.documentsIssued(JAN_1, JAN_31).rows()).isEmpty();
    }

    @Test
    void theConstructionSeriesHoldsSalesAndServiceButNotBills() {
        constructionInvoice(mine, "SCH/C0001/2027", "SALES", "2027-01-04", "APPROVED");
        constructionInvoice(mine, "SCH/C0002/2027", "SERVICE", "2027-01-05", "CANCELLED");
        constructionInvoice(mine, "SCH/C0003/2027", "SALES", "2027-01-06", "PENDING");
        constructionInvoice(mine, "SCH-PB-0001/2027", "PURCHASE", "2027-01-06", "APPROVED");
        constructionInvoice(mine, "SCH-EB-0001/2027", "EXPENSE", "2027-01-06", "APPROVED");
        constructionInvoice(mine, "CINV-2027-000009", "PURCHASE", "2027-01-07", "APPROVED");

        DocumentsIssuedReport report = service.documentsIssued(JAN_1, JAN_31);

        assertThat(report.rows()).singleElement().satisfies(row -> {
            assertThat(row.series()).isEqualTo(Series.CONSTRUCTION_INVOICE);
            assertThat(row.numberShape()).isEqualTo("SCH/CNNNN/YYYY");
            assertThat(row.firstNumber()).isEqualTo("SCH/C0001/2027");
            assertThat(row.lastNumber()).isEqualTo("SCH/C0003/2027");
            assertThat(row.totalIssued()).isEqualTo(3);
            assertThat(row.cancelledCount()).isEqualTo(1);
            assertThat(row.draftCount()).isEqualTo(1);
            assertThat(row.netIssued()).isEqualTo(2);
        });
    }

    @Test
    void earlierShapeNumbersInTheRangeGetRowsOfTheirOwn() {
        invoice(mine, "INV-2027-000011", "2027-01-02", "ISSUED");
        invoice(mine, "INV-2027-000012", "2027-01-03", "CANCELLED");
        invoice(mine, "SCH/0013/2027", "2027-01-04", "ISSUED");
        constructionInvoice(mine, "CINV-2027-000004", "SERVICE", "2027-01-02", "SENT");
        constructionInvoice(mine, "SCH/C0005/2027", "SALES", "2027-01-04", "APPROVED");

        DocumentsIssuedReport report = service.documentsIssued(JAN_1, JAN_31);

        assertThat(report.rows()).extracting(SeriesRow::series, SeriesRow::numberShape,
                        SeriesRow::firstNumber, SeriesRow::lastNumber, SeriesRow::totalIssued,
                        SeriesRow::cancelledCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Series.INVOICE, "INV-2027-NNNNNN",
                                "INV-2027-000011", "INV-2027-000012", 2L, 1L),
                        org.assertj.core.groups.Tuple.tuple(Series.INVOICE, "SCH/NNNN/YYYY",
                                "SCH/0013/2027", "SCH/0013/2027", 1L, 0L),
                        org.assertj.core.groups.Tuple.tuple(Series.CONSTRUCTION_INVOICE, "CINV-2027-NNNNNN",
                                "CINV-2027-000004", "CINV-2027-000004", 1L, 0L),
                        org.assertj.core.groups.Tuple.tuple(Series.CONSTRUCTION_INVOICE, "SCH/CNNNN/YYYY",
                                "SCH/C0005/2027", "SCH/C0005/2027", 1L, 0L));
    }

    @Test
    void anArInvoiceRaisedFromAConstructionInvoiceIsLeftOutAndCountedAsExcluded() {
        invoice(mine, "SCH/0001/2027", "2027-01-05", "ISSUED");
        invoice(mine, "SCH/0002/2027", "2027-01-06", "ISSUED");
        execute("INSERT INTO construction_invoices (organization_id, invoice_number, type, project_id, "
                + "issue_date, due_date, status, ar_invoice_id) SELECT " + mine + ", 'SCH/C0001/2027', 'SALES', 1, "
                + "DATE '2027-01-06', DATE '2027-01-06', 'APPROVED', id FROM invoices WHERE organization_id = "
                + mine + " AND invoice_number = 'SCH/0002/2027'");

        DocumentsIssuedReport report = service.documentsIssued(JAN_1, JAN_31);

        assertThat(report.rows()).extracting(SeriesRow::series, SeriesRow::firstNumber, SeriesRow::lastNumber,
                        SeriesRow::totalIssued, SeriesRow::excludedLinkedCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Series.INVOICE, "SCH/0001/2027", "SCH/0001/2027", 1L, 1L),
                        org.assertj.core.groups.Tuple.tuple(Series.CONSTRUCTION_INVOICE, "SCH/C0001/2027",
                                "SCH/C0001/2027", 1L, 0L));
    }

    @Test
    void refusesARangeThatEndsBeforeItStarts() {
        assertThatThrownBy(() -> service.documentsIssued(JAN_31, JAN_1))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void refusesACallerWithNoOrganization() {
        TenantContext.clear();
        TenantContext.setBypass(true);
        try {
            assertThatThrownBy(() -> service.documentsIssued(JAN_1, JAN_31))
                    .isInstanceOf(TenantIdMissingException.class);
        } finally {
            TenantContext.setBypass(false);
        }
    }

    private long organization(String email) {
        return ((Number) entityManager.createNativeQuery("INSERT INTO organization (organization_name, "
                + "organization_address, organization_email, organization_phone) VALUES ('Numbering Co', "
                + "'Chennai', '" + email + "', '0000000000') RETURNING id").getSingleResult()).longValue();
    }

    private void invoice(long org, String number, String date, String status) {
        execute("WITH customer AS (INSERT INTO customers (organization_id, code, name) VALUES (" + org + ", '"
                + number + "', 'Customer') RETURNING id) "
                + "INSERT INTO invoices (organization_id, invoice_number, customer_id, invoice_date, due_date, status) "
                + "SELECT " + org + ", '" + number + "', id, DATE '" + date + "', DATE '" + date + "', '"
                + status + "' FROM customer");
    }

    private void constructionInvoice(long org, String number, String type, String date, String status) {
        execute("INSERT INTO construction_invoices (organization_id, invoice_number, type, project_id, "
                + "issue_date, due_date, status) VALUES (" + org + ", '" + number + "', '" + type
                + "', 1, DATE '" + date + "', DATE '" + date + "', '" + status + "')");
    }

    private void execute(String sql) {
        entityManager.createNativeQuery(sql).executeUpdate();
    }
}
