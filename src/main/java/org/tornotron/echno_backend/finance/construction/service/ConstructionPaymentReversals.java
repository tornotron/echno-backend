package org.tornotron.echno_backend.finance.construction.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.finance.construction.ConstructionPaymentVoucherStatus;
import org.tornotron.echno_backend.finance.construction.domain.ConstructionPayment;
import org.tornotron.echno_backend.finance.construction.repositories.ConstructionPaymentRepository;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePayment;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePaymentSource;

import java.util.UUID;

/**
 * Reverses a completed construction payment voucher by marking it REVERSED.
 *
 * <p>A voucher is one payment charged to one project, naming at most one bill, so its reversal
 * never needs the second approval. It has nothing else to undo: a voucher posts no journal entry,
 * and it never moved its construction invoice's paid amount, which is recorded on the invoice by a
 * separate action ({@code ConstructionInvoiceService.recordPayment}). Taking the voucher's amount
 * off that invoice here would undo a figure the voucher never wrote.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConstructionPaymentReversals implements ReversiblePaymentSource {

    private final ConstructionPaymentRepository paymentRepo;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public PaymentReversalType type() {
        return PaymentReversalType.CONSTRUCTION_PAYMENT;
    }

    @Override
    @Transactional(readOnly = true)
    public ReversiblePayment describe(UUID paymentId) {
        ConstructionPayment payment = paymentRepo.findByIdAndOrganizationId(paymentId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(paymentId));
        return new ReversiblePayment(type(), payment.getId(), payment.getPaymentNumber(), payment.getProjectId(),
                payment.getAmount(), 1, blocker(payment));
    }

    @Override
    @Transactional
    public ReversiblePayment lockAndDescribe(UUID paymentId) {
        ConstructionPayment payment = lock(paymentId);
        return new ReversiblePayment(type(), payment.getId(), payment.getPaymentNumber(), payment.getProjectId(),
                payment.getAmount(), 1, blocker(payment));
    }

    @Override
    @Transactional
    public UUID reverse(UUID paymentId, String reason, Long actor) {
        ConstructionPayment payment = lock(paymentId);
        String blocker = blocker(payment);
        if (blocker != null) {
            throw new InvalidRequestException(blocker);
        }
        payment.setStatus(ConstructionPaymentVoucherStatus.REVERSED);
        paymentRepo.save(payment);
        log.info("Reversed construction payment {} ({})", payment.getPaymentNumber(), payment.getAmount());
        return null;
    }

    /** The voucher under its row lock, read again even where this transaction already loaded it. */
    private ConstructionPayment lock(UUID paymentId) {
        ConstructionPayment payment = paymentRepo.lockByIdAndOrganizationId(paymentId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(paymentId));
        entityManager.refresh(payment);
        return payment;
    }

    private static String blocker(ConstructionPayment payment) {
        return switch (payment.getStatus()) {
            case COMPLETED -> null;
            case REVERSED -> "Construction payment " + payment.getPaymentNumber() + " has already been reversed.";
            default -> "Construction payment " + payment.getPaymentNumber() + " is " + payment.getStatus()
                    + ". Only a completed payment has been posted and can be reversed.";
        };
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Construction payment with ID " + id + " was not found in this organization");
    }
}
