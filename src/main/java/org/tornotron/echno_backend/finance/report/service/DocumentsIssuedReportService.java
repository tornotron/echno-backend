package org.tornotron.echno_backend.finance.report.service;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.TenantIdMissingException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.Series;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.SeriesRow;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The GST documents-issued summary (GSTR-1 Table 13): for each outward invoice series, the first
 * and last number dated in a range, how many there are, and how many of them are cancelled.
 *
 * <p>Two series exist: customer (AR) invoices, {@code SCH/0123/2027}, and outward construction
 * invoices, sales and service, {@code SCH/C0123/2027}. Approving a sales or service construction
 * invoice also raises an AR invoice for its receivable ({@code construction_invoices.ar_invoice_id}).
 * The construction invoice is the tax invoice the customer received; the AR invoice is its internal
 * receivable record, so it is left out of the customer invoice counts and reported only as
 * {@code excludedLinkedCount}. Records raised now are numbered in a series of their own,
 * {@code SCH-AR-0001/2027}, and get a row with nothing counted; records raised before that series
 * existed took numbers in the invoice series, so ranges from then can show gaps where they sit.
 * Purchase and expense bills are other parties'
 * invoices and are left out; the product has no credit or debit notes. Both series are gap-free and
 * an issued invoice is cancelled, never deleted, so every number drawn in the range is counted.
 *
 * <p>Each number shape is a row of its own, so first and last always compare like with like:
 * <ul>
 *   <li>the current GST shape, one row per organization prefix (a prefix change starts a new
 *       row; the sequence runs on underneath);</li>
 *   <li>the earlier shape ({@code INV-2026-000012}, {@code CINV-2026-000004}), one row per year
 *       label, because the earlier counters restarted every fiscal year;</li>
 *   <li>receivable records raised from construction invoices ({@code SCH-AR-0001/2027}), one row
 *       per organization prefix, counting nothing and reporting them as excluded;</li>
 *   <li>anything else, one row per series, ordered by the number's text.</li>
 * </ul>
 *
 * <p>Native SQL bypasses the Hibernate {@code orgFilter}, so both reads name the organization
 * explicitly, and a caller with no organization in context is refused rather than shown every
 * organization's numbers.
 */
@Service
@RequiredArgsConstructor
public class DocumentsIssuedReportService {

    static final String INVOICE_LABEL = "Customer invoices";
    static final String CONSTRUCTION_LABEL = "Construction invoices (sales and service)";
    static final String LINKED_RECEIVABLE_LABEL = "Receivable records of construction invoices";

    private static final Pattern INVOICE_CURRENT =
            Pattern.compile("^([A-Z0-9]{2,5})/([0-9]{1,18})/([0-9]{2}|[0-9]{4})$");
    private static final Pattern INVOICE_EARLIER = Pattern.compile("^INV-([0-9]{4})-([0-9]{1,18})$");
    private static final Pattern CONSTRUCTION_CURRENT =
            Pattern.compile("^([A-Z0-9]{2,5})/C([0-9]{1,18})/([0-9]{2}|[0-9]{4})$");
    private static final Pattern CONSTRUCTION_EARLIER = Pattern.compile("^CINV-([0-9]{4})-([0-9]{1,18})$");
    private static final Pattern LINKED_RECEIVABLE =
            Pattern.compile("^([A-Z0-9]{2,5})-AR-([0-9]{1,18})(/[0-9]{2})?/[0-9]{4}$");
    private static final String LINKED_KEY = "linked:";

    /** Statuses in which a document holds its number but has not gone to the customer. */
    private static final Set<String> NOT_YET_ISSUED = Set.of("DRAFT", "PENDING");
    private static final String CANCELLED = "CANCELLED";

    private final EntityManager em;

    /**
     * Builds the summary for the current organization over {@code fromDate} to {@code toDate},
     * both inclusive, on the document date (invoice date, construction invoice issue date).
     *
     * @throws InvalidRequestException  if {@code toDate} is before {@code fromDate}
     * @throws TenantIdMissingException if no organization is in context
     */
    @Transactional(readOnly = true)
    public DocumentsIssuedReport documentsIssued(LocalDate fromDate, LocalDate toDate) {
        if (toDate.isBefore(fromDate)) {
            throw new InvalidRequestException(
                    "The end date (" + toDate + ") cannot be before the start date (" + fromDate + ")");
        }
        Long orgId = TenantContext.getCurrentOrgId();
        if (orgId == null) {
            throw new TenantIdMissingException(
                    "No organization context set; the documents-issued summary is per organization");
        }

        List<NumberedDocument> invoices = read("""
                SELECT i.invoice_number, i.status,
                       EXISTS (SELECT 1 FROM construction_invoices ci
                               WHERE ci.ar_invoice_id = i.id AND ci.organization_id = :orgId) AS linked
                FROM invoices i
                WHERE i.organization_id = :orgId AND i.invoice_date BETWEEN :fromDate AND :toDate
                """, orgId, fromDate, toDate);
        List<NumberedDocument> constructionInvoices = read("""
                SELECT invoice_number, status, false AS linked FROM construction_invoices
                WHERE organization_id = :orgId AND issue_date BETWEEN :fromDate AND :toDate
                  AND type IN ('SALES', 'SERVICE')
                """, orgId, fromDate, toDate);

        List<SeriesRow> rows = new ArrayList<>();
        rows.addAll(summarise(Series.INVOICE, invoices));
        rows.addAll(summarise(Series.CONSTRUCTION_INVOICE, constructionInvoices));
        return new DocumentsIssuedReport(fromDate, toDate, rows);
    }

    private List<NumberedDocument> read(String sql, Long orgId, LocalDate fromDate, LocalDate toDate) {
        @SuppressWarnings("unchecked")
        List<Object[]> raw = em.createNativeQuery(sql)
                .setParameter("orgId", orgId)
                .setParameter("fromDate", fromDate)
                .setParameter("toDate", toDate)
                .getResultList();
        return raw.stream()
                .map(r -> new NumberedDocument((String) r[0], (String) r[1], Boolean.TRUE.equals(r[2])))
                .toList();
    }

    /**
     * A number, the status of the document that carries it, and whether it is an AR invoice raised
     * from a construction invoice (counted only as excluded).
     */
    record NumberedDocument(String number, String status, boolean linked) {

        NumberedDocument(String number, String status) {
            this(number, status, false);
        }
    }

    /**
     * Groups one series' documents by number shape and summarises each group. Pure, so the
     * grouping and ordering rules can be pinned without a database.
     */
    static List<SeriesRow> summarise(Series series, List<NumberedDocument> documents) {
        Map<String, Group> groups = new LinkedHashMap<>();
        for (NumberedDocument document : documents) {
            Shape shape = shapeOf(series, document.number());
            groups.computeIfAbsent(shape.key(), key -> new Group(shape)).add(document, shape);
        }
        return groups.values().stream()
                .sorted(Comparator.comparingInt((Group g) -> g.shape.rank())
                        .thenComparing(g -> g.shape.key()))
                .map(group -> group.toRow(series))
                .toList();
    }

    private static Shape shapeOf(Series series, String number) {
        Pattern current = series == Series.INVOICE ? INVOICE_CURRENT : CONSTRUCTION_CURRENT;
        Pattern earlier = series == Series.INVOICE ? INVOICE_EARLIER : CONSTRUCTION_EARLIER;
        String seriesCode = series == Series.INVOICE ? "" : "C";
        if (number != null) {
            Matcher matcher = earlier.matcher(number);
            if (matcher.matches()) {
                String year = matcher.group(1);
                String code = series == Series.INVOICE ? "INV" : "CINV";
                return new Shape(0, "earlier:" + year, code + "-" + year + "-NNNNNN",
                        Long.parseLong(matcher.group(2)));
            }
            matcher = current.matcher(number);
            if (matcher.matches()) {
                String prefix = matcher.group(1);
                String year = matcher.group(3).length() == 4 ? "YYYY" : "YY";
                // A two-digit year is the same series written shorter past sequence 9999.
                return new Shape(1, "current:" + prefix, prefix + "/" + seriesCode + "NNNN/" + year,
                        Long.parseLong(matcher.group(2)));
            }
            matcher = LINKED_RECEIVABLE.matcher(number);
            if (series == Series.INVOICE && matcher.matches()) {
                String prefix = matcher.group(1);
                String month = matcher.group(3) == null ? "" : "/MM";
                return new Shape(2, LINKED_KEY + prefix, prefix + "-AR-NNNN" + month + "/YYYY",
                        Long.parseLong(matcher.group(2)));
            }
        }
        return new Shape(3, "other", "other", null);
    }

    /**
     * A number shape: where its row sorts, what keys it, how it is described, and the number's
     * sequence within it (null for an unrecognised shape, which then sorts by text).
     */
    private record Shape(int rank, String key, String description, Long sequence) {
    }

    private static final class Group {
        private final Shape shape;
        private String first;
        private String last;
        private Long firstSequence;
        private Long lastSequence;
        private long total;
        private long cancelled;
        private long drafts;
        private long excludedLinked;
        private boolean sawFourDigitYear;
        private boolean sawTwoDigitYear;

        Group(Shape shape) {
            this.shape = shape;
        }

        void add(NumberedDocument document, Shape documentShape) {
            if (document.linked()) {
                excludedLinked++;
                return;
            }
            Long sequence = documentShape.sequence();
            total++;
            if (CANCELLED.equals(document.status())) {
                cancelled++;
            } else if (NOT_YET_ISSUED.contains(document.status())) {
                drafts++;
            }
            if (documentShape.description().endsWith("/YYYY")) {
                sawFourDigitYear = true;
            } else if (documentShape.description().endsWith("/YY")) {
                sawTwoDigitYear = true;
            }
            String number = document.number() == null ? "" : document.number();
            if (first == null || isBefore(number, sequence, first, firstSequence)) {
                first = number;
                firstSequence = sequence;
            }
            if (last == null || isBefore(last, lastSequence, number, sequence)) {
                last = number;
                lastSequence = sequence;
            }
        }

        private static boolean isBefore(String a, Long aSequence, String b, Long bSequence) {
            if (aSequence != null && bSequence != null && !aSequence.equals(bSequence)) {
                return aSequence < bSequence;
            }
            return a.compareTo(b) < 0;
        }

        SeriesRow toRow(Series series) {
            String description = shape.description();
            if (sawFourDigitYear && sawTwoDigitYear) {
                description = description.substring(0, description.lastIndexOf('/')) + "/YYYY or YY";
            }
            String label = series == Series.INVOICE ? INVOICE_LABEL : CONSTRUCTION_LABEL;
            if (shape.key().startsWith(LINKED_KEY)) {
                label = LINKED_RECEIVABLE_LABEL;
            }
            return new SeriesRow(series, label,
                    description, first, last, total, cancelled, drafts, total - cancelled, excludedLinked);
        }
    }
}
