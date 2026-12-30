package org.tornotron.echno_backend.finance.report.service;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.Series;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.SeriesRow;
import org.tornotron.echno_backend.finance.report.service.DocumentsIssuedReportService.NumberedDocument;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How one series' numbers are grouped into rows: by shape, with first and last taken by sequence
 * and never by text, a prefix change starting a new row, the earlier per-year counters each a row,
 * and an unrecognised number kept on a row of its own instead of dropped.
 */
class DocumentsIssuedSummaryTest {

    @Test
    void firstAndLastFollowTheSequenceNotTheText() {
        List<SeriesRow> rows = DocumentsIssuedReportService.summarise(Series.INVOICE, List.of(
                doc("SCH/10000/27", "ISSUED"),
                doc("SCH/9999/2027", "ISSUED"),
                doc("SCH/0998/2027", "ISSUED")));

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.firstNumber()).isEqualTo("SCH/0998/2027");
            assertThat(row.lastNumber()).isEqualTo("SCH/10000/27");
            assertThat(row.numberShape()).isEqualTo("SCH/NNNN/YYYY or YY");
        });
    }

    @Test
    void aPrefixChangeStartsARowAndTheEarlierYearsEachHaveOne() {
        List<SeriesRow> rows = DocumentsIssuedReportService.summarise(Series.INVOICE, List.of(
                doc("NEW/0031/2027", "ISSUED"),
                doc("SCH/0030/2027", "ISSUED"),
                doc("INV-2027-000002", "ISSUED"),
                doc("INV-2026-000090", "CANCELLED")));

        assertThat(rows).extracting(SeriesRow::numberShape)
                .containsExactly("INV-2026-NNNNNN", "INV-2027-NNNNNN", "NEW/NNNN/YYYY", "SCH/NNNN/YYYY");
        assertThat(rows.get(0).cancelledCount()).isEqualTo(1);
        assertThat(rows.get(0).netIssued()).isZero();
    }

    @Test
    void anUnrecognisedNumberIsCountedOnARowOfItsOwn() {
        List<SeriesRow> rows = DocumentsIssuedReportService.summarise(Series.CONSTRUCTION_INVOICE, List.of(
                doc("SCH/C0001/2027", "APPROVED"),
                doc("HAND-ENTERED-7", "SENT")));

        assertThat(rows).extracting(SeriesRow::numberShape).containsExactly("SCH/CNNNN/YYYY", "other");
        assertThat(rows.get(1).firstNumber()).isEqualTo("HAND-ENTERED-7");
        assertThat(rows.get(1).totalIssued()).isEqualTo(1);
    }

    @Test
    void aLinkedInvoiceIsExcludedFromEveryCountAndFromFirstAndLast() {
        List<SeriesRow> rows = DocumentsIssuedReportService.summarise(Series.INVOICE, List.of(
                new NumberedDocument("SCH/0005/2027", "ISSUED", true),
                new NumberedDocument("SCH/0006/2027", "CANCELLED", true)));

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.totalIssued()).isZero();
            assertThat(row.cancelledCount()).isZero();
            assertThat(row.netIssued()).isZero();
            assertThat(row.firstNumber()).isNull();
            assertThat(row.lastNumber()).isNull();
            assertThat(row.excludedLinkedCount()).isEqualTo(2);
        });
    }

    @Test
    void receivableRecordsGetARowOfTheirOwnWithNothingCounted() {
        List<SeriesRow> rows = DocumentsIssuedReportService.summarise(Series.INVOICE, List.of(
                new NumberedDocument("SCH/0001/2027", "ISSUED"),
                new NumberedDocument("SCH-AR-0001/2027", "ISSUED", true),
                new NumberedDocument("SCH-AR-0002/2027", "CANCELLED", true)));

        assertThat(rows).extracting(SeriesRow::seriesLabel, SeriesRow::numberShape, SeriesRow::totalIssued,
                        SeriesRow::excludedLinkedCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Customer invoices", "SCH/NNNN/YYYY", 1L, 0L),
                        org.assertj.core.groups.Tuple.tuple("Receivable records of construction invoices",
                                "SCH-AR-NNNN/YYYY", 0L, 2L));
    }

    @Test
    void noDocumentsNoRows() {
        assertThat(DocumentsIssuedReportService.summarise(Series.INVOICE, List.of())).isEmpty();
    }

    private static NumberedDocument doc(String number, String status) {
        return new NumberedDocument(number, status);
    }
}
