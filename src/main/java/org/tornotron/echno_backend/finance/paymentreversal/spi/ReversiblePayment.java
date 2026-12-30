package org.tornotron.echno_backend.finance.paymentreversal.spi;

import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One posted payment as a reversal request sees it.
 *
 * @param type      The kind of payment.
 * @param id        Its id within that kind.
 * @param number    How the payment is named to a person, kept on the request.
 * @param projectId The project it is charged to, or null for a payment on no project.
 * @param amount    The amount the reversal would take back.
 * @param billCount How many bills the payment is applied to. More than one needs a second approval.
 * @param blocker   Why it cannot be reversed right now, or null when it can.
 */
public record ReversiblePayment(PaymentReversalType type, UUID id, String number, Long projectId,
                                BigDecimal amount, int billCount, String blocker) {

    public boolean touchesSeveralBills() {
        return billCount > 1;
    }

    public String describe() {
        return switch (type) {
            case CUSTOMER_RECEIPT -> "Customer payment " + number;
            case CONSTRUCTION_PAYMENT -> "Construction payment " + number;
            case CONTRACT_BILL_PAYMENT -> "Contractor bill payment " + number;
        };
    }
}
