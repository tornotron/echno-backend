package org.tornotron.echno_backend.common.documentnumber;

import java.util.ArrayList;
import java.util.List;

/**
 * Where each running counter's issued numbers can be found, and the statements that raise the
 * counters to the highest of them. Changeset {@code 160-seed-document-counter} ran the same statements
 * once at upgrade, and {@link DocumentCounterReconcile} runs these on every start. A test holds this
 * list to every per-table statement of that changeset (families added since have a statement here
 * only); the first statement, which reads
 * {@code document_number_sequence}, may go when that table is dropped.
 *
 * <p>Every statement is upward only ({@code greatest} on conflict), so running it while numbers are
 * being drawn, or on two replicas at once, never lowers a counter. Sequences are read through
 * {@code DECIMAL} and capped at 18 digits, because a text value with leading zeros cast straight to an
 * integer can be read as octal.
 */
public final class DocumentCounterSources {

    private static final String STANDARD = "'^[A-Z0-9]{2,5}-%s-[0-9]{1,18}(/[0-9]{2})?/[0-9]{4}$'";
    private static final String EARLIER = "'^%s-[0-9]{4}-[0-9]{1,18}$'";

    private DocumentCounterSources() {
    }

    /** The statements, in the order the changeset runs them. */
    public static List<String> statements() {
        List<String> statements = new ArrayList<>();
        statements.add("""
                INSERT INTO document_counter
                    (organization_id, document_type, last_allocated, created_at, updated_at)
                SELECT organization_id, document_type, MAX(last_allocated),
                       current_timestamp, current_timestamp
                FROM document_number_sequence
                GROUP BY organization_id, document_type
                ON CONFLICT (organization_id, document_type)
                DO UPDATE SET last_allocated = greatest(document_counter.last_allocated,
                                                        excluded.last_allocated);
                """);
        standard(statements, DocumentNumberType.EXPENSE, "expenses", "expense_number");
        standard(statements, DocumentNumberType.RECEIPT, "receipts", "receipt_number");
        standard(statements, DocumentNumberType.PAYMENT, "payments", "payment_number");
        standard(statements, DocumentNumberType.JOURNAL_ENTRY, "journal_entries", "entry_number");
        standard(statements, DocumentNumberType.CONSTRUCTION_PAYMENT, "construction_payments", "payment_number");
        standard(statements, DocumentNumberType.INSPECTION, "inspections", "inspection_number");
        standard(statements, DocumentNumberType.NCR, "ncrs", "ncr_number");
        standard(statements, DocumentNumberType.PURCHASE_ORDER, "purchase_order", "po_number");
        standard(statements, DocumentNumberType.SITE_TRANSFER, "site_transfer", "transfer_number");
        standard(statements, DocumentNumberType.INDENT, "indent", "indent_number");
        standard(statements, DocumentNumberType.GOODS_RECEIVED_NOTE, "goods_received_note", "grn_number");
        standard(statements, DocumentNumberType.LEAVE_REQUEST, "leave_request", "request_number");
        statements.add(statement(DocumentNumberType.INVOICE,
                part(earlier("invoice_number"), "invoices", "invoice_number", EARLIER.formatted("INV"), ""),
                part("CAST(split_part(invoice_number, '/', 2) AS DECIMAL)", "invoices", "invoice_number",
                        "'^[A-Z0-9]{2,5}/[0-9]{1,18}/([0-9]{2}|[0-9]{4})$'", "")));
        // The outward series continues above every earlier CINV number, whatever its type, so no
        // outward number repeats one issued before the series split.
        statements.add(statement(DocumentNumberType.CONSTRUCTION_INVOICE,
                part(earlier("invoice_number"), "construction_invoices", "invoice_number",
                        EARLIER.formatted("CINV"), ""),
                part("CAST(substring(split_part(invoice_number, '/', 2), 2) AS DECIMAL)", "construction_invoices",
                        "invoice_number", "'^[A-Z0-9]{2,5}/C[0-9]{1,18}/([0-9]{2}|[0-9]{4})$'", "")));
        bill(statements, DocumentNumberType.CONSTRUCTION_PURCHASE_BILL, "PURCHASE");
        bill(statements, DocumentNumberType.CONSTRUCTION_EXPENSE_BILL, "EXPENSE");
        // Added after changeset 160, so it has no statement there and needs none: the family's
        // first number was drawn after the counter table existed.
        standard(statements, DocumentNumberType.LINKED_RECEIVABLE, "invoices", "invoice_number");
        return statements;
    }

    private static void standard(List<String> statements, DocumentNumberType type, String table, String column) {
        statements.add(statement(type,
                part(earlier(column), table, column, EARLIER.formatted(type.getCode()), ""),
                part(current(column), table, column, STANDARD.formatted(type.getCode()), "")));
    }

    private static void bill(List<String> statements, DocumentNumberType type, String invoiceType) {
        statements.add(statement(type,
                part(earlier("invoice_number"), "construction_invoices", "invoice_number",
                        EARLIER.formatted("CINV"), "\n  AND type = '" + invoiceType + "'"),
                part(current("invoice_number"), "construction_invoices", "invoice_number",
                        STANDARD.formatted(type.getCode()), "")));
    }

    private static String earlier(String column) {
        return "CAST(split_part(" + column + ", '-', 3) AS DECIMAL)";
    }

    private static String current(String column) {
        return "CAST(split_part(split_part(" + column + ", '/', 1), '-', 3) AS DECIMAL)";
    }

    private static String part(String sequence, String table, String column, String regex, String extra) {
        return "SELECT organization_id, " + sequence + " AS seq FROM " + table + "\n"
                + "WHERE organization_id IS NOT NULL AND " + column + " ~ " + regex + extra;
    }

    private static String statement(DocumentNumberType type, String earlier, String current) {
        return "INSERT INTO document_counter\n"
                + "    (organization_id, document_type, last_allocated, created_at, updated_at)\n"
                + "SELECT organization_id, '" + type.name() + "', CAST(MAX(seq) AS INT8), current_timestamp, current_timestamp\n"
                + "FROM (\n"
                + earlier + "\nUNION ALL\n" + current + "\n"
                + ") AS issued\n"
                + "GROUP BY organization_id\n"
                + "ON CONFLICT (organization_id, document_type)\n"
                + "DO UPDATE SET last_allocated = greatest(document_counter.last_allocated,\n"
                + "                                        excluded.last_allocated);\n";
    }
}
