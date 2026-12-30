package org.tornotron.echno_backend.modules.workprogress.billing.payment;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillEventType;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillPaymentState;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillStatus;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBill;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBillEvent;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizerChangedException;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizers;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.BillPaymentDto;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.BillPaymentsDto;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.RaiseBillPaymentRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.dto.RecordBillPaymentRequest;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.BillPaymentGateways;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.PayoutCommand;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.PayoutLookup;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.gateway.PayoutResult;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBillEventRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBillRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingSupport;
import org.tornotron.echno_backend.modules.workprogress.time.AuditTime;
import org.tornotron.echno_backend.modules.workprogress.time.WorkProgressClock;
import org.tornotron.echno_backend.payable.Payable;
import org.tornotron.echno_backend.payable.PayableRepository;
import org.tornotron.echno_backend.payable.PayableService;
import org.tornotron.echno_backend.subcontract.SubContract;

/**
 * The state of a bill's payments, one short transaction at a time. {@link BillPaymentService} calls
 * the provider between these, never inside one, so no database lock is held across a network call and
 * an answer that gets lost leaves a row saying what is known.
 *
 * <p>The payable is the record of what was paid. Raising and authorizing check against it under its row
 * lock, which is also what keeps a bill to one payment in flight; settling and reversing go through
 * {@link PayableService}, the same way Finance records a payment.
 *
 * <p>Every step after raising belongs to the project's payment authorizer ({@link PaymentAuthorizers}),
 * checked under the payment's lock, and the authorizer never signs a payment they raised.
 */
@Slf4j
@Component
public class BillPaymentStore {

    private static final String PROVIDER_ACTOR = "Payment provider";

    private final ContractBillPaymentRepository payments;
    private final ContractBillRepository bills;
    private final ContractBillEventRepository events;
    private final PayableRepository payableRepository;
    private final PayableService payables;
    private final BillPaymentGateways gateways;
    private final BillingSupport support;
    private final PaymentAuthorizers authorizers;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    public BillPaymentStore(ContractBillPaymentRepository payments, ContractBillRepository bills,
                            ContractBillEventRepository events, PayableRepository payableRepository,
                            PayableService payables, BillPaymentGateways gateways, BillingSupport support,
                            PaymentAuthorizers authorizers, @WorkProgressClock Clock clock) {
        this.payments = payments;
        this.bills = bills;
        this.events = events;
        this.payableRepository = payableRepository;
        this.payables = payables;
        this.gateways = gateways;
        this.support = support;
        this.authorizers = authorizers;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- reads

    /** A bill's payments as the reader sees them: what they may do to each, and why not. */
    @Transactional(readOnly = true)
    public BillPaymentsDto view(UUID billId, Long reader) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBill bill = requireBill(billId, orgId);
        SubContract contract = support.requireContract(bill.getSubContractId(), orgId);
        Payable payable = bill.getPayableId() == null ? null
                : payableRepository.findByIdAndOrganization_Id(bill.getPayableId(), orgId).orElse(null);
        PaymentAuthorizers.Holder holder = authorizers.holderOf(orgId, bill.getProjectId()).orElse(null);
        boolean readerHoldsTheAuthority = authorizers.callerHoldsTheAuthority(bill.getProjectId());
        List<BillPaymentDto> rows = payments.findForBill(orgId, billId).stream()
                .map(p -> toDto(p, orgId, holder, reader, readerHoldsTheAuthority)).toList();
        return new BillPaymentsDto(bill.getId(), bill.getBillNumber(), gateways.providerFor(orgId),
                bill.getPayableId(), payable == null ? null : payable.getAmountRecorded(),
                payable == null ? null : paid(payable), payable == null ? null : payable.getAmountDue(),
                paymentState(bill, payable), rows.stream().anyMatch(row -> row.status().isInFlight()),
                hasBeneficiary(contract), bill.getProjectId(), holder == null ? null : holder.employeeId(),
                holder == null ? null : holder.name(), holder != null && holder.active(),
                (holder != null && holder.is(reader)) || readerHoldsTheAuthority, rows);
    }

    /**
     * Refuses anyone without the payment authority on the project, for a step taken outside a transaction.
     *
     * @throws org.springframework.security.access.AccessDeniedException if the user does not hold it
     */
    @Transactional(readOnly = true)
    public void requireAuthority(UUID paymentId, Long actor) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = require(paymentId);
        authorizers.require(orgId, requireBill(payment.getBillId(), orgId).getProjectId(), actor);
    }

    /**
     * Which naming of the project's payment authorizer is in force for this payment, read when an
     * authorization starts so that {@link #authorize} can refuse it if the naming moves meanwhile.
     */
    @Transactional(readOnly = true)
    public PaymentAuthorizers.Stamp authorizerStamp(UUID paymentId) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = require(paymentId);
        return authorizers.stampOf(orgId, requireBill(payment.getBillId(), orgId).getProjectId());
    }

    /** What a payment is and where it stands, for deciding what to do next outside a transaction. */
    @Transactional(readOnly = true)
    public PaymentStep step(UUID paymentId) {
        ContractBillPayment payment = require(paymentId);
        return new PaymentStep(payment.getBillId(), payment.getStatus(), payment.getProvider());
    }

    public record PaymentStep(UUID billId, BillPaymentStatus status, BillPaymentProvider provider) {}

    @Transactional(readOnly = true)
    public PayoutCommand commandFor(UUID paymentId) {
        ContractBillPayment payment = require(paymentId);
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBill bill = requireBill(payment.getBillId(), orgId);
        SubContract contract = support.requireContract(bill.getSubContractId(), orgId);
        requireBeneficiary(contract);
        return new PayoutCommand(payment.getId(), payment.getAmount(),
                BillingSupport.contractRef(contract) + " " + bill.getBillNumber(), contract.getContractorName(),
                contract.getContractorEmail(), contract.getContractorPhone(), contract.getBankAccountNumber().trim(),
                contract.getBankIfsc().trim());
    }

    @Transactional(readOnly = true)
    public PayoutLookup lookupFor(UUID paymentId) {
        ContractBillPayment payment = require(paymentId);
        return new PayoutLookup(payment.getId(), payment.getProviderRef(), payment.getAmount());
    }

    // ---------------------------------------------------------------- the two signatures

    /**
     * Raises a payment on an approved bill.
     *
     * @throws InvalidRequestException if the bill is not approved, nothing is due, the amount is more
     *         than is due, a payment is already in flight, or a provider would have no one to pay
     */
    @Transactional
    public void raise(UUID billId, RaiseBillPaymentRequest req, Long requester) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBill bill = requireBill(billId, orgId);
        if (bill.getStatus() != BillStatus.APPROVED) {
            throw new InvalidRequestException("Bill " + bill.getBillNumber() + " is "
                    + bill.getStatus().name().toLowerCase() + "; only an approved bill can be paid");
        }
        if (bill.getPayableId() == null) {
            throw new InvalidRequestException("Bill " + bill.getBillNumber() + " came to nothing payable");
        }
        if (requester == null) {
            throw new InvalidRequestException("This session resolves to no user of the organization, and a "
                    + "payment has to say who raised it");
        }
        // The row lock serializes two people raising at once, and a raise against a payment being recorded.
        Payable payable = lockPayable(bill, orgId);
        if (payments.existsForBillInStatus(orgId, billId, BillPaymentStatus.IN_FLIGHT)) {
            throw new InvalidRequestException("Bill " + bill.getBillNumber()
                    + " already has a payment in progress; finish or reject that one first");
        }
        BigDecimal amount = BillPaymentAmounts.money(req.amount());
        requireWithinDue(bill, payable, amount);

        BillPaymentProvider provider = gateways.providerFor(orgId);
        ContractBillPayment payment = new ContractBillPayment();
        payment.setOrganization(bill.getOrganization());
        payment.setBillId(billId);
        payment.setPayableId(payable.getId());
        payment.setAmount(amount);
        payment.setStatus(BillPaymentStatus.REQUESTED);
        payment.setProvider(provider);
        payment.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        payment.setRequestedBy(requester);
        payment.setRequestedAt(now());
        if (provider != BillPaymentProvider.MANUAL) {
            SubContract contract = support.requireContract(bill.getSubContractId(), orgId);
            requireBeneficiary(contract);
            String account = contract.getBankAccountNumber().trim();
            payment.setBeneficiaryName(contract.getContractorName());
            payment.setBeneficiaryIfsc(contract.getBankIfsc().trim());
            payment.setBeneficiaryAccountLast4(account.substring(Math.max(0, account.length() - 4)));
        }
        ContractBillPayment saved = payments.save(payment);
        record(bill, BillEventType.PAYMENT_REQUESTED, label(saved) + " of " + rupees(amount) + " raised"
                + (amount.compareTo(payable.getAmountDue()) < 0 ? " as a part payment" : ""), requester);
    }

    /**
     * Gives a requested payment its second signature, which the project's payment authorizer, or someone
     * whose role holds {@code progress-bills:authorize-payment} on the project, can give, and never on a
     * payment they raised. Such a payment waits for someone else who holds the authority.
     *
     * <p>The authority is checked under the lock on the project's authorizer row, so naming another
     * authorizer cannot land between the check and the signature (#1211).
     *
     * @param startedUnder the naming of the authorizer read when the authorization began
     *        ({@link #authorizerStamp}); {@code null} skips that comparison
     * @throws org.springframework.security.access.AccessDeniedException if the user holds the authority by
     *         neither route
     * @throws PaymentAuthorizerChangedException if the project named another authorizer, or none, since
     *         {@code startedUnder} and the user does not hold the authority through their role
     * @throws InvalidRequestException if they raised it, it is not waiting for a signature, or it is now
     *         more than is due
     */
    @Transactional
    public void authorize(UUID paymentId, Long authorizer, PaymentAuthorizers.Stamp startedUnder) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = lock(paymentId, orgId);
        if (payment.getStatus() != BillPaymentStatus.REQUESTED) {
            throw new InvalidRequestException("This payment is " + statusText(payment)
                    + "; only a requested payment can be authorized");
        }
        if (authorizer == null) {
            throw new InvalidRequestException("This session resolves to no user of the organization, and an "
                    + "authorization has to say who gave it");
        }
        ContractBill bill = requireBill(payment.getBillId(), orgId);
        BillPaymentAuthority capacity = authorizers.requireForSigning(orgId, bill.getProjectId(), authorizer, startedUnder);
        if (authorizer.equals(payment.getRequestedBy())) {
            throw new InvalidRequestException("You raised this payment, so the second signature has to come from "
                    + "someone else. A system admin or a project manager can name another payment authorizer for "
                    + "the project; until then it waits.");
        }
        // Finance may have recorded a payment since this was raised.
        requireWithinDue(bill, lockPayable(bill, orgId), payment.getAmount());
        payment.setStatus(BillPaymentStatus.AUTHORIZED);
        payment.setAuthorizedBy(authorizer);
        payment.setAuthorizedAt(now());
        payment.setSelfAuthorized(false);
        payment.setAuthorizedAs(capacity);
        payments.save(payment);
        record(bill, BillEventType.PAYMENT_AUTHORIZED, label(payment) + " of " + rupees(payment.getAmount())
                + (capacity == BillPaymentAuthority.PROJECT_AUTHORIZER
                        ? " authorized by the project's payment authorizer"
                        : " authorized under the payment authority of the signer's role"), authorizer);
    }

    /**
     * Declines a payment before any money moved, which is the project's payment authorizer's to do,
     * including on a payment they raised themselves. A payment a provider has acknowledged cannot be
     * rejected, since only the provider can end it now.
     */
    @Transactional
    public void reject(UUID paymentId, String reason, Long actor) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = lock(paymentId, orgId);
        authorizers.requireForSigning(orgId, requireBill(payment.getBillId(), orgId).getProjectId(), actor, null);
        boolean waiting = payment.getStatus() == BillPaymentStatus.REQUESTED;
        boolean unsent = payment.getStatus() == BillPaymentStatus.AUTHORIZED && payment.getProviderRef() == null;
        if (!waiting && !unsent) {
            throw new InvalidRequestException("This payment is " + statusText(payment) + " and can no longer be rejected");
        }
        payment.setStatus(BillPaymentStatus.REJECTED);
        payment.setFailureReason(reason.trim());
        payments.save(payment);
        record(requireBill(payment.getBillId(), orgId), BillEventType.PAYMENT_REJECTED,
                label(payment) + " of " + rupees(payment.getAmount()) + " rejected: " + reason.trim(), actor);
    }

    /** Says an authorized manual payment was made from the bank, which settles it. The authorizer's to do. */
    @Transactional
    public void recordManual(UUID paymentId, RecordBillPaymentRequest req, Long actor) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = lock(paymentId, orgId);
        authorizers.requireForSigning(orgId, requireBill(payment.getBillId(), orgId).getProjectId(), actor, null);
        if (payment.getProvider() != BillPaymentProvider.MANUAL) {
            throw new InvalidRequestException("This payment is carried by " + payment.getProvider()
                    + ", which reports the outcome itself");
        }
        if (payment.getStatus() != BillPaymentStatus.AUTHORIZED) {
            throw new InvalidRequestException("This payment is " + statusText(payment)
                    + "; only an authorized payment can be recorded as paid");
        }
        if (req.paidOn().isAfter(LocalDate.now(clock))) {
            throw new InvalidRequestException("The payment date cannot be in the future");
        }
        payment.setBankReference(req.bankReference().trim());
        payment.setPaidOn(req.paidOn());
        settle(payment, orgId, actor, null);
    }

    // ---------------------------------------------------------------- what a provider says

    /** Records that the provider gave no answer, leaving the payment able to be sent again. */
    @Transactional
    public void noteProviderUnreachable(UUID paymentId, String message) {
        ContractBillPayment payment = lock(paymentId, TenantContext.getCurrentOrgId());
        if (payment.getStatus().isInFlight()) {
            payment.setLastError(message);
            payments.save(payment);
        }
    }

    /**
     * Applies a provider's answer. It only ever moves a payment forward, so a replayed or late answer
     * changes nothing. The one exception is a settlement of a payment rejected after a send whose answer
     * was lost: the money has gone, which is a fact the record has to show.
     */
    @Transactional
    public void applyOutcome(UUID paymentId, PayoutResult result) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = lockFresh(paymentId, orgId);
        if (result.amountPaise() != null
                && result.amountPaise() != BillPaymentAmounts.toPaise(payment.getAmount())) {
            log.error("Bill payment {}: the provider reports {} paise, the payment is for {}; ignoring its answer",
                    paymentId, result.amountPaise(), payment.getAmount());
            return;
        }
        if (result.providerRef() != null && payment.getProviderRef() == null) {
            payment.setProviderRef(result.providerRef());
        }
        if (result.bankReference() != null) {
            payment.setBankReference(result.bankReference());
        }
        BillPaymentStatus status = payment.getStatus();
        switch (result.outcome()) {
            case PROCESSING -> {
                payment.setLastError(null);
                if (status == BillPaymentStatus.AUTHORIZED) {
                    payment.setStatus(BillPaymentStatus.PROCESSING);
                    record(requireBill(payment.getBillId(), orgId), BillEventType.PAYMENT_SENT,
                            label(payment) + " of " + rupees(payment.getAmount()) + " sent to the provider", null);
                }
                payments.save(payment);
            }
            case SETTLED -> {
                payment.setLastError(null);
                if (status.isInFlight() || status == BillPaymentStatus.REJECTED) {
                    payment.setPaidOn(LocalDate.now(clock));
                    settle(payment, orgId, null, status == BillPaymentStatus.REJECTED
                            ? "This payment had been rejected after a send with no answer, and the provider paid it. " : null);
                } else {
                    payments.save(payment);
                }
            }
            case FAILED -> {
                if (status.isInFlight()) {
                    fail(payment, orgId, result.failureReason());
                } else {
                    payments.save(payment);
                }
            }
            case REVERSED -> {
                if (status == BillPaymentStatus.SETTLED) {
                    reverse(payment, orgId, result.failureReason());
                } else if (status.isInFlight()) {
                    fail(payment, orgId, result.failureReason());
                } else {
                    payments.save(payment);
                }
            }
        }
    }

    private void settle(ContractBillPayment payment, Long orgId, Long actor, String prefix) {
        ContractBill bill = requireBill(payment.getBillId(), orgId);
        Payable payable = lockPayable(bill, orgId);
        BigDecimal due = payable.getAmountDue();
        // The money has gone either way, so a payable with less due than this settles for what it has
        // and the timeline says so. Refusing would lose the fact.
        BigDecimal applied = payment.getAmount().min(due.max(BigDecimal.ZERO));
        if (applied.signum() > 0) {
            payables.recordPayment(payable.getId(), applied);
        }
        payment.setAppliedAmount(applied);
        payment.setStatus(BillPaymentStatus.SETTLED);
        payment.setSettledAt(now());
        payments.save(payment);
        String note = (prefix == null ? "" : prefix) + label(payment) + " of " + rupees(payment.getAmount()) + " paid"
                + (payment.getBankReference() == null ? "" : ", reference " + payment.getBankReference());
        if (applied.compareTo(payment.getAmount()) < 0) {
            note += ". Only " + rupees(applied) + " was due on the payable by then, so finance has to reconcile the difference";
            log.warn("Bill payment {} settled for {} with {} due on payable {}", payment.getId(), payment.getAmount(),
                    due, payable.getId());
        }
        record(bill, BillEventType.PAYMENT_SETTLED, note, actor);
    }

    private void fail(ContractBillPayment payment, Long orgId, String reason) {
        String why = reason == null || reason.isBlank() ? "No reason given" : reason;
        payment.setStatus(BillPaymentStatus.FAILED);
        payment.setFailureReason(why);
        payment.setLastError(null);
        payments.save(payment);
        record(requireBill(payment.getBillId(), orgId), BillEventType.PAYMENT_FAILED,
                label(payment) + " of " + rupees(payment.getAmount()) + " failed: " + why, null);
    }

    private void reverse(ContractBillPayment payment, Long orgId, String reason) {
        String why = reason == null || reason.isBlank() ? "No reason given" : reason;
        reverse(payment, orgId, why, null, " returned by the bank: ");
    }

    /**
     * Gives a settled payment back to the payable and marks it reversed, recording on the bill's
     * timeline how it came back: returned by the bank, or reversed on an approved request.
     */
    private void reverse(ContractBillPayment payment, Long orgId, String why, Long actor, String how) {
        ContractBill bill = requireBill(payment.getBillId(), orgId);
        lockPayable(bill, orgId);
        BigDecimal applied = payment.getAppliedAmount();
        if (applied != null && applied.signum() > 0) {
            payables.reversePayment(payment.getPayableId(), applied);
        }
        payment.setStatus(BillPaymentStatus.REVERSED);
        payment.setFailureReason(why);
        payments.save(payment);
        record(bill, BillEventType.PAYMENT_REVERSED, label(payment) + " of " + rupees(payment.getAmount())
                + how + why, actor);
    }

    // ---------------------------------------------------------------- reversal on request

    /** What a payment reversal request needs to know about one payment. */
    public record ReversalFacts(UUID paymentId, String billNumber, Long projectId, BigDecimal amount,
                                String bankReference, BillPaymentStatus status) {}

    /** The bill each of these payments pays, by payment id, within the current organization. */
    @Transactional(readOnly = true)
    public Map<UUID, UUID> billIdsOf(Collection<UUID> paymentIds) {
        if (paymentIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> billIds = new HashMap<>();
        for (ContractBillPaymentRepository.PaymentBill row
                : payments.findBillIds(TenantContext.getCurrentOrgId(), paymentIds)) {
            billIds.put(row.getPaymentId(), row.getBillId());
        }
        return billIds;
    }

    /** The payment as a reversal request sees it, or empty where this organization has no such payment. */
    @Transactional(readOnly = true)
    public Optional<ReversalFacts> reversalFacts(UUID paymentId) {
        Long orgId = TenantContext.getCurrentOrgId();
        return payments.findScoped(paymentId, orgId).map(payment -> factsOf(payment, orgId));
    }

    /**
     * The same, read under the payment's row lock, which a provider's answer ({@link #applyOutcome})
     * also takes first. An approval deciding on these facts and a bank return therefore run one
     * after the other, and the later one sees what the earlier one did.
     */
    @Transactional
    public Optional<ReversalFacts> lockedReversalFacts(UUID paymentId) {
        Long orgId = TenantContext.getCurrentOrgId();
        return payments.lockScoped(paymentId, orgId).map(payment -> {
            entityManager.refresh(payment);
            return factsOf(payment, orgId);
        });
    }

    private ReversalFacts factsOf(ContractBillPayment payment, Long orgId) {
        ContractBill bill = requireBill(payment.getBillId(), orgId);
        BigDecimal amount = payment.getAppliedAmount() != null ? payment.getAppliedAmount() : payment.getAmount();
        return new ReversalFacts(payment.getId(), bill.getBillNumber(), bill.getProjectId(), amount,
                payment.getBankReference(), payment.getStatus());
    }

    /**
     * Reverses a settled payment on an approved payment reversal request: the same undoing as a bank
     * return, under the same locks, the payment's and then the payable's.
     *
     * @throws InvalidRequestException if the payment is not settled.
     */
    @Transactional
    public void reverseOnRequest(UUID paymentId, String reason, Long actor) {
        Long orgId = TenantContext.getCurrentOrgId();
        ContractBillPayment payment = lockFresh(paymentId, orgId);
        if (payment.getStatus() != BillPaymentStatus.SETTLED) {
            throw new InvalidRequestException(label(payment) + " " + paymentId + " is " + statusText(payment)
                    + "; only a settled payment can be reversed");
        }
        reverse(payment, orgId, reason, actor, " reversed on an approved request: ");
    }

    // ---------------------------------------------------------------- helpers

    private ContractBillPayment require(UUID id) {
        return payments.findScoped(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + id));
    }

    private ContractBillPayment lock(UUID id, Long orgId) {
        return payments.lockScoped(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + id));
    }

    /**
     * The payment under its row lock, read again even where this transaction already loaded it: the
     * lock query hands back a copy already in the persistence context as it stands, which is stale
     * if another transaction changed the row before the lock was granted.
     */
    private ContractBillPayment lockFresh(UUID id, Long orgId) {
        ContractBillPayment payment = lock(id, orgId);
        entityManager.refresh(payment);
        return payment;
    }

    private ContractBill requireBill(UUID id, Long orgId) {
        return bills.findScoped(id, orgId).orElseThrow(() -> new ResourceNotFoundException("Bill not found: " + id));
    }

    private Payable lockPayable(ContractBill bill, Long orgId) {
        return payableRepository.lockByIdAndOrganizationId(bill.getPayableId(), orgId)
                .orElseThrow(() -> new ResourceNotFoundException("The payable of bill " + bill.getBillNumber() + " was not found"));
    }

    private static void requireWithinDue(ContractBill bill, Payable payable, BigDecimal amount) {
        BigDecimal due = payable.getAmountDue();
        if (due.signum() <= 0) {
            throw new InvalidRequestException("Bill " + bill.getBillNumber() + " is fully paid");
        }
        if (amount.compareTo(due) > 0) {
            throw new InvalidRequestException("Only " + rupees(due) + " is due on bill " + bill.getBillNumber());
        }
    }

    private static boolean hasBeneficiary(SubContract contract) {
        return notBlank(contract.getBankAccountNumber()) && notBlank(contract.getBankIfsc());
    }

    private static void requireBeneficiary(SubContract contract) {
        if (!hasBeneficiary(contract)) {
            throw new InvalidRequestException("Subcontract " + BillingSupport.contractRef(contract)
                    + " has no bank account number and IFSC; add them to the sub-contract before paying through the provider");
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static BigDecimal paid(Payable payable) {
        return payable.getAmountPaid() == null ? BigDecimal.ZERO : payable.getAmountPaid();
    }

    private static BillPaymentState paymentState(ContractBill bill, Payable payable) {
        if (bill.getStatus() != BillStatus.APPROVED) {
            return null;
        }
        if (payable == null) {
            return BillPaymentState.NOTHING_PAYABLE;
        }
        if (paid(payable).signum() == 0) {
            return BillPaymentState.UNPAID;
        }
        return payable.getAmountDue().signum() > 0 ? BillPaymentState.PART_PAID : BillPaymentState.PAID;
    }

    private static String label(ContractBillPayment payment) {
        return payment.getProvider() == BillPaymentProvider.FAKE ? "Test payment" : "Payment";
    }

    private static String statusText(ContractBillPayment payment) {
        return payment.getStatus().name().toLowerCase();
    }

    private static String rupees(BigDecimal amount) {
        return "Rs. " + amount.toPlainString();
    }

    /** An audit timestamp: UTC, though the clock carries the sites' zone. */
    private LocalDateTime now() {
        return AuditTime.utcNow(clock);
    }

    private void record(ContractBill bill, BillEventType type, String note, Long actor) {
        ContractBillEvent event = new ContractBillEvent();
        event.setOrganization(bill.getOrganization());
        event.setBillId(bill.getId());
        event.setType(type);
        event.setNote(note);
        event.setActorUserId(actor);
        event.setActorName(actor == null ? PROVIDER_ACTOR : support.nameOf(actor, bill.getOrganization().getId()));
        events.save(event);
    }

    private BillPaymentDto toDto(ContractBillPayment p, Long orgId, PaymentAuthorizers.Holder holder, Long reader,
                                 boolean readerHoldsTheAuthority) {
        BillPaymentAuthorizeBlock block = authorizeBlock(p, holder, reader, readerHoldsTheAuthority);
        return new BillPaymentDto(p.getId(), p.getBillId(), p.getAmount(), p.getAppliedAmount(), p.getStatus(),
                p.getProvider(), p.getProvider() == BillPaymentProvider.FAKE, p.getBankReference(), p.getPaidOn(),
                p.getBeneficiaryName(), p.getBeneficiaryIfsc(), p.getBeneficiaryAccountLast4(), p.getNote(),
                p.getFailureReason(), p.getLastError(), support.nameOf(p.getRequestedBy(), orgId), p.getRequestedAt(),
                support.nameOf(p.getAuthorizedBy(), orgId), p.getAuthorizedAt(), p.isSelfAuthorized(),
                p.getAuthorizedAs(), p.getSettledAt(), p.getStatus() == BillPaymentStatus.REQUESTED && block == null,
                block);
    }

    /** Why the reader cannot authorize a requested payment, the same rules {@link #authorize} applies. */
    static BillPaymentAuthorizeBlock authorizeBlock(ContractBillPayment p, PaymentAuthorizers.Holder holder, Long reader,
                                                    boolean readerHoldsTheAuthority) {
        if (p.getStatus() != BillPaymentStatus.REQUESTED) {
            return null;
        }
        if ((holder != null && holder.is(reader)) || readerHoldsTheAuthority) {
            return reader != null && reader.equals(p.getRequestedBy()) ? BillPaymentAuthorizeBlock.OWN_REQUEST : null;
        }
        if (holder == null || !holder.active()) {
            return BillPaymentAuthorizeBlock.NO_AUTHORIZER;
        }
        return holder.is(p.getRequestedBy())
                ? BillPaymentAuthorizeBlock.RAISED_BY_THE_AUTHORIZER
                : BillPaymentAuthorizeBlock.NOT_THE_AUTHORIZER;
    }
}
