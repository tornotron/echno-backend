package org.tornotron.echno_backend.finance.paymentreversal.spi;

import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;

import java.util.UUID;

/**
 * One kind of posted payment that a reversal request can name, and how it is undone.
 *
 * <p>The request flow ({@code PaymentReversalService}) owns who may ask and who may decide. Each
 * kind of payment owns what reversing it means: which rows it locks, which balances it moves back
 * and whether it has a journal to counter. A module contributes a kind by declaring a bean of this
 * type, so the request flow never reaches into the module.
 */
public interface ReversiblePaymentSource {

    /** The kind of payment this source answers for. */
    PaymentReversalType type();

    /**
     * The payment as it stands, within the current organization.
     *
     * @throws org.tornotron.echno_backend.common.exception.ResourceNotFoundException if there is no
     *         such payment in the current organization.
     */
    ReversiblePayment describe(UUID paymentId);

    /**
     * The payment as it stands, read under its row lock: the lock the posting path and every other
     * writer of the payment take. An approval decides on this, so a change committed by another
     * writer before the lock is seen, and nothing can change it between the decision and
     * {@link #reverse}, which runs in the same transaction. The state is read again from the
     * database even when the payment is already loaded in this transaction.
     *
     * @throws org.tornotron.echno_backend.common.exception.ResourceNotFoundException if there is no
     *         such payment in the current organization.
     */
    ReversiblePayment lockAndDescribe(UUID paymentId);

    /**
     * Reverses the payment, inside the approval's transaction.
     *
     * <p>Locks the payment and the bills it was applied to the way the posting path locks them,
     * checks again that the payment can be reversed, takes it off each bill, counters its journal
     * where it has one, and marks it reversed.
     *
     * @param paymentId The payment.
     * @param reason    Why it is being reversed, as the requester gave it.
     * @param actor     The user whose approval executes the reversal.
     * @return The id of the reversing journal entry, or null where the payment has no journal.
     * @throws org.tornotron.echno_backend.common.exception.InvalidRequestException if the payment can
     *         no longer be reversed.
     */
    UUID reverse(UUID paymentId, String reason, Long actor);
}
