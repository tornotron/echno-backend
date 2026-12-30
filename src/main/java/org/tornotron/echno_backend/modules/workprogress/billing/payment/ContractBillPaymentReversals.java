package org.tornotron.echno_backend.modules.workprogress.billing.payment;

import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePayment;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePaymentSource;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Contractor bill payments as a kind of payment the payment reversal request can name. A payment
 * pays one bill on the bill's project, so it never needs the second approval. Reversing it is what
 * a bank return already does ({@link BillPaymentStore#reverseOnRequest}): the applied amount goes
 * back to the bill's payable, the payment is marked REVERSED and the bill's timeline says so. The
 * bank-return path through the provider's answer is unchanged.
 */
@Component
public class ContractBillPaymentReversals implements ReversiblePaymentSource {

    private final BillPaymentStore store;

    public ContractBillPaymentReversals(BillPaymentStore store) {
        this.store = store;
    }

    @Override
    public PaymentReversalType type() {
        return PaymentReversalType.CONTRACT_BILL_PAYMENT;
    }

    @Override
    public ReversiblePayment describe(UUID paymentId) {
        return describe(store.reversalFacts(paymentId), paymentId);
    }

    private ReversiblePayment describe(Optional<BillPaymentStore.ReversalFacts> found, UUID paymentId) {
        BillPaymentStore.ReversalFacts facts = found
                .orElseThrow(() -> new ResourceNotFoundException("Contractor bill payment with ID " + paymentId
                        + " was not found in this organization"));
        String number = facts.billNumber() + (facts.bankReference() == null ? "" : " / " + facts.bankReference());
        return new ReversiblePayment(type(), facts.paymentId(), number, facts.projectId(), facts.amount(), 1,
                blocker(number, facts.status()));
    }

    @Override
    public ReversiblePayment lockAndDescribe(UUID paymentId) {
        return describe(store.lockedReversalFacts(paymentId), paymentId);
    }

    @Override
    public Map<UUID, UUID> billIdsOf(Collection<UUID> paymentIds) {
        return store.billIdsOf(paymentIds);
    }

    @Override
    public UUID reverse(UUID paymentId, String reason, Long actor) {
        store.reverseOnRequest(paymentId, reason, actor);
        return null;
    }

    private static String blocker(String number, BillPaymentStatus status) {
        return switch (status) {
            case SETTLED -> null;
            case REVERSED -> "Contractor bill payment " + number + " has already been reversed.";
            default -> "Contractor bill payment " + number + " is " + status
                    + ". Only a settled payment has been posted and can be reversed.";
        };
    }
}
