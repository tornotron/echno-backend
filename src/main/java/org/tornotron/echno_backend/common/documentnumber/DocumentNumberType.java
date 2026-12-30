package org.tornotron.echno_backend.common.documentnumber;

import org.springframework.lang.Nullable;

/**
 * The document families that carry a server-allocated number, the code each one wears, whether it
 * is a GST tax document, and which transaction its number is drawn in.
 *
 * <p>The name of the constant is what goes into the {@code document_type} column of
 * {@code document_counter}, so renaming one orphans that tenant's counter and starts its numbering
 * again from one. Add constants, do not rename them.
 *
 * <p>A number reads {@code <org prefix>-<code>-<sequence>/<year>}, or
 * {@code <org prefix>-<code>-<sequence>/<month>/<year>} when the organization includes the month,
 * for example {@code SCH-PO-0042/2027}. A GST tax document uses the compact form
 * {@code <org prefix>/<series><sequence>/<year>}, for example {@code SCH/0123/2027}, because GST
 * caps an invoice number at 16 characters. See {@link DocumentNumberFormat}.
 */
public enum DocumentNumberType {

    /** Site transfers, {@code SCH-TRF-0001/2027}. */
    SITE_TRANSFER("TRF", null, Drawing.CALLERS_TRANSACTION),

    /** Purchase orders, {@code SCH-PO-0001/2027}. */
    PURCHASE_ORDER("PO", null, Drawing.CALLERS_TRANSACTION),

    /** Material indents, {@code SCH-IND-0001/2027}. */
    INDENT("IND", null, Drawing.CALLERS_TRANSACTION),

    /** Goods received notes, {@code SCH-GRN-0001/2027}. */
    GOODS_RECEIVED_NOTE("GRN", null, Drawing.CALLERS_TRANSACTION),

    /** Leave requests, {@code SCH-LR-0001/2027}. */
    LEAVE_REQUEST("LR", null, Drawing.CALLERS_TRANSACTION),

    /** Inspections, including compliance inspections and reinspections, {@code SCH-INSP-0001/2027}. */
    INSPECTION("INSP", null, Drawing.OWN_TRANSACTION),

    /** Non-conformance reports, {@code SCH-NCR-0001/2027}. */
    NCR("NCR", null, Drawing.OWN_TRANSACTION),

    /**
     * Customer (AR) invoices, a GST tax invoice: {@code SCH/0001/2027}. The series code is empty,
     * so this is the organization's plain invoice series. Gap-free: drawn in the creating
     * transaction, so a create that fails gives its number back.
     */
    INVOICE("INV", "", Drawing.CALLERS_TRANSACTION),

    /** Payments against customer invoices, {@code SCH-PAY-0001/2027}. */
    PAYMENT("PAY", null, Drawing.OWN_TRANSACTION),

    /** Journal entries, {@code SCH-JE-0001/2027}. */
    JOURNAL_ENTRY("JE", null, Drawing.OWN_TRANSACTION),

    /**
     * Outward construction invoices (sales and service, including RA and milestone bills), a GST tax
     * invoice: {@code SCH/C0001/2027}. The {@code C} series code keeps them apart from
     * {@link #INVOICE}, which has a counter of its own: without it both families would print
     * {@code SCH/0001/2027}, and GST needs an invoice number to be unique across every series the
     * organization issues. Gap-free, like {@link #INVOICE}.
     */
    CONSTRUCTION_INVOICE("CINV", "C", Drawing.CALLERS_TRANSACTION),

    /**
     * Purchase bills recorded as construction invoices, {@code SCH-PB-0001/2027}. Another party's
     * invoice entered in our books, so not part of our outward GST invoice series.
     */
    CONSTRUCTION_PURCHASE_BILL("PB", null, Drawing.OWN_TRANSACTION),

    /**
     * Expense bills recorded as construction invoices, {@code SCH-EB-0001/2027}. Like purchase
     * bills, another party's invoice, so not part of our outward GST invoice series.
     */
    CONSTRUCTION_EXPENSE_BILL("EB", null, Drawing.OWN_TRANSACTION),

    /** Payments against construction invoices, {@code SCH-CPMT-0001/2027}. */
    CONSTRUCTION_PAYMENT("CPMT", null, Drawing.OWN_TRANSACTION),

    /** Expenses, {@code SCH-EXP-0001/2027}. */
    EXPENSE("EXP", null, Drawing.OWN_TRANSACTION),

    /** Receipts, {@code SCH-RCP-0001/2027}. */
    RECEIPT("RCP", null, Drawing.OWN_TRANSACTION),

    /**
     * AR invoices raised automatically when a sales or service construction invoice is approved,
     * {@code SCH-AR-0001/2027}. Each is the receivable record of that construction invoice, which is
     * the tax invoice the customer receives, so it is not a GST document of its own and stays out of
     * the {@link #INVOICE} series: that series then holds genuine customer invoices only and stays
     * gap-free. Gap-free itself, drawn in the approval's transaction. Records raised before this
     * family existed keep the {@link #INVOICE} numbers they were given.
     */
    LINKED_RECEIVABLE("AR", null, Drawing.CALLERS_TRANSACTION);

    /**
     * Which transaction a family's number is drawn in. {@link DocumentNumberAllocator#issue} reads
     * it, so moving a family from one mode to the other is a change to its constant here and to its
     * create flow, never to the allocator or the other callers.
     */
    public enum Drawing {

        /**
         * The caller's transaction: the counter moves only if the document is saved, so a rolled
         * back create leaves no gap. The counter row stays locked until the caller commits, and
         * the caller must restart its whole unit of work on SQLSTATE 40001 through
         * {@link org.tornotron.echno_backend.common.retry.TransactionRetryTemplate}.
         */
        CALLERS_TRANSACTION,

        /**
         * A short transaction of the allocator's own, committed before the number is returned and
         * restarted by the allocator on 40001. A create that later rolls back leaves a gap.
         */
        OWN_TRANSACTION
    }

    private final String code;
    @Nullable
    private final String gstSeries;
    private final Drawing drawing;

    DocumentNumberType(String code, @Nullable String gstSeries, Drawing drawing) {
        this.code = code;
        this.gstSeries = gstSeries;
        this.drawing = drawing;
    }

    /**
     * The family's code, for example {@code PO}. It is the middle part of a number, and the whole
     * prefix of the numbers issued before the organization prefix existed ({@code PO-2026-000007}).
     */
    public String getCode() {
        return code;
    }

    /** Whether the number goes on a GST tax document and so must fit in 16 characters. */
    public boolean isGstTaxDocument() {
        return gstSeries != null;
    }

    /**
     * The series code that opens the sequence in the compact GST form: empty for the plain invoice
     * series, null for a family that is not a GST tax document.
     */
    @Nullable
    public String getGstSeries() {
        return gstSeries;
    }

    /** Which transaction this family's number is drawn in. */
    public Drawing getDrawing() {
        return drawing;
    }
}
