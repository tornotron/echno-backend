package org.tornotron.echno_backend.common.documentnumber;

/**
 * The document families that carry a server-allocated number, the prefix each one wears and
 * the year its counter runs over.
 *
 * <p>The name of the constant is what goes into the {@code document_type} column of
 * {@code document_number_sequence}, so renaming one orphans that tenant's counter and starts
 * its numbering again from one. Add constants, do not rename them.
 *
 * <p>The prefixes and years are the ones each family has always printed, so a number issued
 * after a family moved onto this allocator reads and sorts the same as the ones before it.
 * The procurement and leave families were numbered by the calendar year; the finance and
 * inspection families came from the old {@code document_sequence} counter, which ran over the
 * Indian fiscal year, and keep doing so.
 */
public enum DocumentNumberType {

    /** Site transfers, {@code TRF-2026-000001}. */
    SITE_TRANSFER("TRF", NumberingYear.CALENDAR),

    /** Purchase orders, {@code PO-2026-000001}. */
    PURCHASE_ORDER("PO", NumberingYear.CALENDAR),

    /** Material indents, {@code IND-2026-000001}. */
    INDENT("IND", NumberingYear.CALENDAR),

    /** Goods received notes, {@code GRN-2026-000001}. */
    GOODS_RECEIVED_NOTE("GRN", NumberingYear.CALENDAR),

    /** Leave requests, {@code LR-2026-000001}. */
    LEAVE_REQUEST("LR", NumberingYear.CALENDAR),

    /** Inspections, including compliance inspections and reinspections, {@code INSP-2027-000001}. */
    INSPECTION("INSP", NumberingYear.FISCAL),

    /** Non-conformance reports, {@code NCR-2027-000001}. */
    NCR("NCR", NumberingYear.FISCAL),

    /** Customer invoices, {@code INV-2027-000001}. */
    INVOICE("INV", NumberingYear.FISCAL),

    /** Payments against customer invoices, {@code PAY-2027-000001}. */
    PAYMENT("PAY", NumberingYear.FISCAL),

    /** Journal entries, {@code JE-2027-000001}. */
    JOURNAL_ENTRY("JE", NumberingYear.FISCAL),

    /** Construction (RA and milestone) invoices, {@code CINV-2027-000001}. */
    CONSTRUCTION_INVOICE("CINV", NumberingYear.FISCAL),

    /** Payments against construction invoices, {@code CPMT-2027-000001}. */
    CONSTRUCTION_PAYMENT("CPMT", NumberingYear.FISCAL),

    /** Expenses, {@code EXP-2027-000001}. */
    EXPENSE("EXP", NumberingYear.FISCAL),

    /** Receipts, {@code RCP-2027-000001}. */
    RECEIPT("RCP", NumberingYear.FISCAL);

    private final String prefix;
    private final NumberingYear numberingYear;

    DocumentNumberType(String prefix, NumberingYear numberingYear) {
        this.prefix = prefix;
        this.numberingYear = numberingYear;
    }

    public String getPrefix() {
        return prefix;
    }

    public NumberingYear getNumberingYear() {
        return numberingYear;
    }
}
