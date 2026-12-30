package org.tornotron.echno_backend.finance.payment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.configuration.MoneyUtils;
import org.tornotron.echno_backend.finance.invoice.InvoiceStatus;
import org.tornotron.echno_backend.finance.invoice.domain.Invoice;
import org.tornotron.echno_backend.finance.invoice.repositories.InvoiceRepository;
import org.tornotron.echno_backend.finance.ledger.dtos.ReverseJournalRequest;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.finance.payment.domain.Payment;
import org.tornotron.echno_backend.finance.payment.domain.PaymentAllocation;
import org.tornotron.echno_backend.finance.payment.domain.PaymentStatus;
import org.tornotron.echno_backend.finance.payment.repositories.PaymentRepository;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePayment;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePaymentSource;

import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Reverses a customer receipt: counters its receipt journal and takes each allocation back off its
 * invoice, so every invoice's paid amount and status return to what they were before the receipt.
 *
 * <p>The locks are the ones {@link PaymentService#record} takes on the way in, the invoices'
 * {@code SELECT ... FOR UPDATE}, taken here in invoice id order, after the payment's own row. The
 * allocations stay on the reversed payment as history; the invoices' paid amounts are what every
 * balance is read from.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CustomerReceiptReversals implements ReversiblePaymentSource {

    /** The source type {@link PaymentService} posts a receipt entry under. */
    static final String JOURNAL_SOURCE = "PAYMENT";

    private final PaymentRepository paymentRepo;
    private final InvoiceRepository invoiceRepo;
    private final JournalPostingService postingService;

    @Override
    public PaymentReversalType type() {
        return PaymentReversalType.CUSTOMER_RECEIPT;
    }

    @Override
    @Transactional(readOnly = true)
    public ReversiblePayment describe(UUID paymentId) {
        Payment payment = paymentRepo.findByIdAndOrganizationId(paymentId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(paymentId));
        return new ReversiblePayment(type(), payment.getId(), payment.getPaymentNumber(), null,
                payment.getAmount(), byInvoice(payment).size(), blocker(payment));
    }

    @Override
    @Transactional
    public UUID reverse(UUID paymentId, String reason, Long actor) {
        Payment payment = paymentRepo.lockByIdAndOrganizationId(paymentId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(paymentId));
        String blocker = blocker(payment);
        if (blocker != null) {
            throw new InvalidRequestException(blocker);
        }

        for (Map.Entry<UUID, BigDecimal> allocation : byInvoice(payment).entrySet()) {
            Invoice invoice = invoiceRepo.findByIdForUpdate(allocation.getKey())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Invoice with ID " + allocation.getKey() + " was not found"));
            unapply(payment, invoice, allocation.getValue());
        }

        UUID reversalEntry = null;
        if (payment.getJournalEntryId() != null) {
            reversalEntry = postingService.reverseOwned(payment.getJournalEntryId(),
                    new ReverseJournalRequest(reason), JOURNAL_SOURCE, payment.getId()).id();
        }
        payment.setStatus(PaymentStatus.REVERSED);
        paymentRepo.save(payment);
        log.info("Reversed customer payment {} ({}) across {} invoice(s), journal {}", payment.getPaymentNumber(),
                payment.getAmount(), payment.getAllocations().size(), reversalEntry);
        return reversalEntry;
    }

    /** Takes one allocation back off its invoice, restoring the status the paid amount implies. */
    private static void unapply(Payment payment, Invoice invoice, BigDecimal allocated) {
        if (invoice.getStatus() != InvoiceStatus.PAID && invoice.getStatus() != InvoiceStatus.PARTIALLY_PAID) {
            throw new InvalidRequestException("Invoice " + invoice.getInvoiceNumber() + " is " + invoice.getStatus()
                    + ", so payment " + payment.getPaymentNumber() + " cannot be taken off it. Only a paid or "
                    + "partly paid invoice carries a payment.");
        }
        BigDecimal paid = MoneyUtils.normalize(invoice.getAmountPaid().subtract(allocated));
        if (paid.signum() < 0) {
            throw new InvalidRequestException("Invoice " + invoice.getInvoiceNumber() + " shows "
                    + invoice.getAmountPaid() + " paid, less than the " + allocated + " payment "
                    + payment.getPaymentNumber() + " applied to it, so the two disagree and nothing was reversed.");
        }
        invoice.setAmountPaid(paid);
        invoice.setStatus(paid.signum() == 0 ? InvoiceStatus.ISSUED : InvoiceStatus.PARTIALLY_PAID);
    }

    /** The amount applied to each invoice, in invoice id order, which is also the order they are locked in. */
    private static Map<UUID, BigDecimal> byInvoice(Payment payment) {
        Map<UUID, BigDecimal> amounts = new TreeMap<>();
        for (PaymentAllocation allocation : payment.getAllocations()) {
            amounts.merge(allocation.getInvoice().getId(), allocation.getAllocatedAmount(), BigDecimal::add);
        }
        return amounts;
    }

    private static String blocker(Payment payment) {
        if (payment.getStatus() == PaymentStatus.REVERSED) {
            return "Customer payment " + payment.getPaymentNumber() + " has already been reversed.";
        }
        return null;
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Customer payment with ID " + id + " was not found in this organization");
    }
}
