package org.tornotron.echno_backend.modules.workprogress.billing.payment;

import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizers;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.BillPaymentsDto;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.ProjectPaymentAuthorizerDto;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.RaiseBillPaymentRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.RecordBillPaymentRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.SetPaymentAuthorizerRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.BillPaymentGatewayException;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.BillPaymentGateways;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.PayoutResult;
import org.tornotron.echno_backend.user.UserContextService;

/**
 * Paying an approved bill: raise, authorize, then either a person records the bank reference or a
 * provider carries it. The project's payment authorizer gives every step after raising. Deliberately not transactional: {@link BillPaymentStore} commits the signature
 * before the provider is called and commits the answer after, so the row always says what is known.
 *
 * <p>A call with no usable answer leaves the payment {@code AUTHORIZED} with the error on it. Calling
 * {@link #sync} sends it again with the same payment id as the idempotency key, so a request that did get
 * through cannot pay twice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillPaymentService {

    private final BillPaymentStore store;
    private final BillPaymentGateways gateways;
    private final UserContextService userContextService;
    private final PaymentAuthorizers authorizers;
    private final TransactionRetryTemplate retry;
    private final ClientRemarkGate clientRemarkGate;

    /** Who authorizes payments on a project's bills. */
    public ProjectPaymentAuthorizerDto authorizer(Long projectId) {
        return authorizers.view(projectId, reader());
    }

    public ProjectPaymentAuthorizerDto setAuthorizer(Long projectId, SetPaymentAuthorizerRequest req) {
        return authorizers.set(projectId, req.employeeId(), reader());
    }

    public ProjectPaymentAuthorizerDto clearAuthorizer(Long projectId) {
        return authorizers.clear(projectId, reader());
    }

    public BillPaymentsDto list(UUID billId) {
        return store.view(billId, reader());
    }

    public BillPaymentsDto raise(UUID billId, RaiseBillPaymentRequest req) {
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.BILL, billId);
        store.raise(billId, req, reader());
        return store.view(billId, reader());
    }

    /**
     * Gives the second signature. The naming of the project's authorizer is read first, and the signature
     * is refused with 409 if it has moved by the time the signature is checked under its lock (#1211).
     * The signing transaction is run again on a serialization failure; it is all database work, so a
     * second attempt repeats nothing outside it.
     */
    public BillPaymentsDto authorize(UUID paymentId) {
        holdWhileBillHasOpenRemark(paymentId);
        Long authorizer = reader();
        PaymentAuthorizers.Stamp startedUnder = store.authorizerStamp(paymentId);
        retry.executeWithoutResult("BillPaymentStore.authorize",
                () -> store.authorize(paymentId, authorizer, startedUnder));
        BillPaymentStore.PaymentStep step = store.step(paymentId);
        if (step.provider() != BillPaymentProvider.MANUAL) {
            send(paymentId, step);
        }
        return store.view(step.billId(), reader());
    }

    /**
     * Raising, signing and recording a payment change the bill, so an open client remark on the bill
     * holds them. Rejecting a payment only stops money and stays open, and so does the provider's sync.
     */
    private void holdWhileBillHasOpenRemark(UUID paymentId) {
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.BILL, store.step(paymentId).billId());
    }

    public BillPaymentsDto reject(UUID paymentId, String reason) {
        store.reject(paymentId, reason, reader());
        return store.view(store.step(paymentId).billId(), reader());
    }

    public BillPaymentsDto record(UUID paymentId, RecordBillPaymentRequest req) {
        holdWhileBillHasOpenRemark(paymentId);
        store.recordManual(paymentId, req, reader());
        return store.view(store.step(paymentId).billId(), reader());
    }

    /**
     * Sends again a payment whose send got no answer, or asks the provider where one stands, for when a
     * webhook was missed.
     *
     * @throws InvalidRequestException if a person, not a provider, finishes this payment
     * @throws org.springframework.security.access.AccessDeniedException if the reader is not the project's
     *         payment authorizer
     */
    public BillPaymentsDto sync(UUID paymentId) {
        store.requireAuthority(paymentId, reader());
        BillPaymentStore.PaymentStep step = store.step(paymentId);
        if (step.provider() == BillPaymentProvider.MANUAL) {
            throw new InvalidRequestException("This payment is manual; record the bank reference when it has been paid");
        }
        if (step.status() == BillPaymentStatus.AUTHORIZED) {
            send(paymentId, step);
        } else if (step.status() == BillPaymentStatus.PROCESSING) {
            fetch(paymentId, step);
        }
        return store.view(step.billId(), reader());
    }

    private Long reader() {
        return userContextService.getCurrentUserId();
    }

    private void send(UUID paymentId, BillPaymentStore.PaymentStep step) {
        ask(paymentId, () -> gateways.require(step.provider(), TenantContext.getCurrentOrgId())
                .send(store.commandFor(paymentId)));
    }

    private void fetch(UUID paymentId, BillPaymentStore.PaymentStep step) {
        ask(paymentId, () -> gateways.require(step.provider(), TenantContext.getCurrentOrgId())
                .fetch(store.lookupFor(paymentId)));
    }

    private void ask(UUID paymentId, java.util.function.Supplier<PayoutResult> call) {
        PayoutResult result;
        try {
            result = call.get();
        } catch (BillPaymentGatewayException e) {
            log.warn("Bill payment {}: no usable answer from the provider", paymentId, e);
            store.noteProviderUnreachable(paymentId, e.getMessage());
            return;
        }
        store.applyOutcome(paymentId, result);
    }
}
