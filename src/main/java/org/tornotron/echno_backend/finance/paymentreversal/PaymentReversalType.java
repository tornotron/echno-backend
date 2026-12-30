package org.tornotron.echno_backend.finance.paymentreversal;

/**
 * The kinds of posted payment a reversal request can name.
 *
 * <p>{@link #CUSTOMER_RECEIPT} is a payment received from a customer and allocated across one or
 * more invoices, with a receipt journal. It sits on no project. {@link #CONSTRUCTION_PAYMENT} is an
 * outgoing payment voucher, charged to one project and naming at most one bill.
 * {@link #CONTRACT_BILL_PAYMENT} is a settled payment of one contractor bill of the Work Progress
 * module, on the bill's project.
 */
public enum PaymentReversalType {
    CUSTOMER_RECEIPT,
    CONSTRUCTION_PAYMENT,
    CONTRACT_BILL_PAYMENT
}
