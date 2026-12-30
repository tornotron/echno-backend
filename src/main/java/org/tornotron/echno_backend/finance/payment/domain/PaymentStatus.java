package org.tornotron.echno_backend.finance.payment.domain;

/**
 * Whether a customer payment still stands. Recording a payment posts it; an approved payment
 * reversal counters its journal, takes its allocations off the invoices and marks it
 * {@link #REVERSED}. A reversed payment stays on the record with its allocations, as history.
 */
public enum PaymentStatus {
    POSTED,
    REVERSED
}
