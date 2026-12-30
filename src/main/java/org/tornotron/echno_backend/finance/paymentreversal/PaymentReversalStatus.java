package org.tornotron.echno_backend.finance.paymentreversal;

/**
 * Where a payment reversal request stands.
 *
 * <p>A request is raised {@link #PENDING}. A payment that touches one bill is reversed on the first
 * approval, which moves the request straight to {@link #APPROVED}. A payment that touches more than
 * one bill needs a second approval: the first moves the request to
 * {@link #AWAITING_SECOND_APPROVAL}, and the second reverses the payment and moves it to
 * {@link #APPROVED}. Either approver may refuse it instead ({@link #REJECTED}), and the requester
 * may withdraw it while it is open ({@link #CANCELLED}). The last three are terminal.
 */
public enum PaymentReversalStatus {
    PENDING,
    AWAITING_SECOND_APPROVAL,
    APPROVED,
    REJECTED,
    CANCELLED;

    /** Whether the request still waits for a decision. */
    public boolean isOpen() {
        return this == PENDING || this == AWAITING_SECOND_APPROVAL;
    }
}
