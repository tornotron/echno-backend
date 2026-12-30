package org.tornotron.echno_backend.finance.report.dtos;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * The GST tax documents an organization numbered in a date range, one row per series and number
 * shape: what GSTR-1 Table 13 ("documents issued during the tax period") asks for.
 *
 * @param fromDate Start of the range, inclusive, on the document date.
 * @param toDate   End of the range, inclusive, on the document date.
 * @param rows     One row per series and number shape with at least one document in the range.
 */
@Schema(description = "GST documents issued in a date range (GSTR-1 Table 13): one row per document series and "
        + "number shape, with the first and last number, the count, the cancelled count and the net issued.")
public record DocumentsIssuedReport(
        @Schema(description = "Start of the range, inclusive, on the document date.", example = "2027-01-01")
        LocalDate fromDate,
        @Schema(description = "End of the range, inclusive, on the document date.", example = "2027-01-31")
        LocalDate toDate,
        @Schema(description = "One row per series and number shape that has a document in the range. Empty when "
                + "nothing was numbered in the range.")
        List<SeriesRow> rows) {

    /** The document series a row belongs to. */
    @Schema(description = "The document series: INVOICE for customer (AR) invoices, CONSTRUCTION_INVOICE for "
            + "outward construction invoices (sales and service).")
    public enum Series {
        INVOICE,
        CONSTRUCTION_INVOICE
    }

    /**
     * One series in one number shape. A series that changed shape in the range (the earlier
     * {@code INV-2027-000012} numbers, then {@code SCH/0013/2027}; or a prefix change) has a row per
     * shape, so first and last never span two shapes.
     *
     * @param series         The document series.
     * @param seriesLabel    The series as a person reads it.
     * @param numberShape    The shape every number on the row shares, for example {@code SCH/NNNN/YYYY}.
     * @param firstNumber    The lowest number on the row.
     * @param lastNumber     The highest number on the row.
     * @param totalIssued    Documents on the row, cancelled and draft ones included.
     * @param cancelledCount Of those, the cancelled ones.
     * @param draftCount     Of those, the ones not yet issued (draft, or awaiting approval).
     * @param netIssued      Total less cancelled.
     * @param excludedLinkedCount Customer invoices on the row's shape raised automatically from a
     *                       construction invoice, left out of every count above (always 0 on a
     *                       construction invoice row).
     */
    @Schema(name = "DocumentsIssuedSeriesRow", description = "One document series in one number shape.")
    public record SeriesRow(
            @Schema(description = "The document series.")
            Series series,
            @Schema(description = "The series as a person reads it. The row of receivable records raised from "
                    + "construction invoices (SCH-AR-NNNN/YYYY, nothing counted) reads \"Receivable records of "
                    + "construction invoices\".", example = "Customer invoices")
            String seriesLabel,
            @Schema(description = "The shape every number on the row shares. N stands for a sequence digit and "
                    + "YYYY or YY for the year label.", example = "SCH/NNNN/YYYY")
            String numberShape,
            @Schema(description = "The lowest number on the row, by sequence. Null when every document of "
                    + "the shape in the range was left out as raised from a construction invoice.",
                    example = "SCH/0101/2027")
            String firstNumber,
            @Schema(description = "The highest number on the row, by sequence. Null under the same "
                    + "condition as firstNumber.", example = "SCH/0123/2027")
            String lastNumber,
            @Schema(description = "Documents on the row dated in the range, cancelled and draft ones included.",
                    example = "23")
            long totalIssued,
            @Schema(description = "Of those, the cancelled ones. A cancelled document keeps its number.",
                    example = "2")
            long cancelledCount,
            @Schema(description = "Of those, the ones not yet issued to the customer (draft, or awaiting "
                    + "approval). They already hold their number in the series.", example = "0")
            long draftCount,
            @Schema(description = "Total less cancelled.", example = "21")
            long netIssued,
            @Schema(description = "Customer invoices in this shape and range that were raised automatically "
                    + "when a sales or service construction invoice was approved. They are the internal "
                    + "receivable record of that construction invoice, which is the tax invoice the customer "
                    + "received, so they are left out of every count on this row and out of first and last. "
                    + "Always 0 on a construction invoice row.", example = "1")
            long excludedLinkedCount) {
    }
}
