package org.tornotron.echno_backend.finance.paymentreversal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.approval.ApprovalParty;
import org.tornotron.echno_backend.common.approval.SelfApprovalPolicy;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalArea;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalStatus;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.domain.PaymentReversal;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.PaymentReversalDto;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.RequestPaymentReversalRequest;
import org.tornotron.echno_backend.finance.paymentreversal.mapper.PaymentReversalMapper;
import org.tornotron.echno_backend.finance.paymentreversal.repositories.PaymentReversalRepository;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePayment;
import org.tornotron.echno_backend.finance.paymentreversal.spi.ReversiblePaymentSource;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ChecksAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.UserNameDirectory;
import org.tornotron.echno_backend.user.UserNameLookup;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Raises, approves and refuses reversals of posted payments.
 *
 * <p>The product owner's rule (30 Dec 2026): a posted payment can be reversed; the project manager
 * raises the request and the finance manager reverses it; a request whose payment touches several
 * bills needs a second, higher approval, given by whichever role each organization chooses. Those
 * three steps are the permissions {@code payment-reversals:create}, {@code :approve} and
 * {@code :approve-multi-bill}, so who does each is a cell on the Roles screen.
 *
 * <p>The shape is {@code DocumentReversalService}'s: a request is raised pending, an approver either
 * executes or refuses it, the requester cannot approve their own request, and every decision locks
 * the request row first. Unlike other documents, a payment reversal allows no break-glass exception
 * at either stage: the requester is refused outright, even when they hold
 * {@code org-admin:approve-own-documents}, so reversing money always takes a second person (and a
 * third for a payment touching several bills). {@link SelfApprovalPolicy} is still consulted after
 * that refusal, for the logging and checks it applies to every approval. A payment touching one bill is reversed on the
 * first approval. One touching several is held after the first approval until a holder of
 * {@code approve-multi-bill}, who is neither the requester nor the first approver, gives the second.
 *
 * <p>What reversing a payment means belongs to its kind ({@link ReversiblePaymentSource}): a
 * customer receipt counters its journal and takes its allocations off each invoice, a construction
 * payment voucher is marked reversed, a contractor bill payment gives its amount back to the bill's
 * payable. The execution runs in the approval's transaction, so a failure leaves the request and the
 * payment as they were.
 *
 * <p>A payment on a project is reached through that project: the caller needs the permission on
 * the payment's project. A customer receipt sits on no project, so only a grant across the
 * organization reaches it.
 */
@Slf4j
@Service
@ChecksAccess({"payment-reversals:read", "payment-reversals:create", "payment-reversals:approve",
        "payment-reversals:approve-multi-bill"})
public class PaymentReversalService {

    private final PaymentReversalRepository reversalRepository;
    private final PaymentReversalMapper mapper;
    private final Map<PaymentReversalType, ReversiblePaymentSource> sources;
    private final TenantEntityHelper tenantEntityHelper;
    private final UserContextService userContextService;
    private final SelfApprovalPolicy selfApprovalPolicy;
    private final CallerAccess access;
    private final UserNameDirectory userNameDirectory;

    public PaymentReversalService(PaymentReversalRepository reversalRepository,
                                  PaymentReversalMapper mapper,
                                  List<ReversiblePaymentSource> sources,
                                  TenantEntityHelper tenantEntityHelper,
                                  UserContextService userContextService,
                                  SelfApprovalPolicy selfApprovalPolicy,
                                  CallerAccess access,
                                  UserNameDirectory userNameDirectory) {
        this.reversalRepository = reversalRepository;
        this.mapper = mapper;
        this.sources = new EnumMap<>(PaymentReversalType.class);
        for (ReversiblePaymentSource source : sources) {
            if (this.sources.put(source.type(), source) != null) {
                throw new IllegalStateException("Two reversal sources answer for " + source.type());
            }
        }
        this.tenantEntityHelper = tenantEntityHelper;
        this.userContextService = userContextService;
        this.selfApprovalPolicy = selfApprovalPolicy;
        this.access = access;
        this.userNameDirectory = userNameDirectory;
    }

    // ---------------------------------------------------------------------------------------
    // Requests
    // ---------------------------------------------------------------------------------------

    /**
     * Raises a reversal request on a posted payment. Refused at once, with the reason, when the
     * payment cannot be reversed or already has an open request, so a request that could not be
     * approved never sits in the queue.
     *
     * @throws ResourceNotFoundException if the payment does not exist in this organization.
     * @throws AccessDeniedException if the caller may not request a reversal of this payment.
     * @throws InvalidRequestException if the payment cannot be reversed or has an open request.
     */
    @Transactional
    public PaymentReversalDto request(RequestPaymentReversalRequest dto) {
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        ReversiblePayment payment = source(dto.paymentType()).describe(dto.paymentId());
        requireReach(payment.projectId(), PaymentReversalArea.CREATE,
                "You may not request a reversal of " + payment.describe());
        Long requester = requireCurrentUserId();
        reversalRepository.findFirstByOrganization_IdAndPaymentTypeAndPaymentIdAndStatusIn(
                        organization.getId(), payment.type(), payment.id(), PaymentReversalRepository.OPEN)
                .ifPresent(open -> {
                    throw new InvalidRequestException(payment.describe() + " already has reversal request "
                            + open.getId() + " awaiting a decision.");
                });
        if (payment.blocker() != null) {
            throw new InvalidRequestException(payment.blocker());
        }

        PaymentReversal reversal = new PaymentReversal();
        reversal.setOrganization(organization);
        reversal.setPaymentType(payment.type());
        reversal.setPaymentId(payment.id());
        reversal.setPaymentNumber(payment.number());
        reversal.setProjectId(payment.projectId());
        reversal.setAmount(payment.amount());
        reversal.setBillCount(payment.billCount());
        reversal.setStatus(PaymentReversalStatus.PENDING);
        reversal.setReason(dto.reason().trim());
        reversal.setRequestedBy(requester);
        reversal.setRequestedAt(LocalDateTime.now());
        PaymentReversal saved = reversalRepository.saveAndFlush(reversal);
        log.info("Payment reversal {} requested on {} by user {}", saved.getId(), payment.describe(), requester);
        return toDto(saved);
    }

    // ---------------------------------------------------------------------------------------
    // Decisions
    // ---------------------------------------------------------------------------------------

    /**
     * The first approval. A payment touching one bill is reversed here; one touching several is
     * held for the second approval.
     *
     * <p>Idempotent under retry: a request this approval already executed is returned as it stands,
     * and so is a multi-bill request the same caller already gave the first approval to.
     *
     * @throws AccessDeniedException if the caller may not approve reversals of this payment.
     * <p>The requester is refused, with no break-glass exception: {@code org-admin:approve-own-documents}
     * does not let anyone approve the reversal of a payment they asked to reverse.
     *
     * @throws InvalidRequestException if the request is decided, is being approved by its requester,
     *         is waiting for its second approval, or the payment can no longer be reversed.
     */
    @Transactional
    public PaymentReversalDto approve(UUID id) {
        PaymentReversal reversal = lock(id);
        requireReach(reversal.getProjectId(), PaymentReversalArea.APPROVE,
                "You may not approve reversals of payment " + reversal.getPaymentNumber());
        Long approver = requireCurrentUserId();
        if (reversal.getStatus() == PaymentReversalStatus.APPROVED) {
            return toDto(reversal);
        }
        if (reversal.getStatus() == PaymentReversalStatus.AWAITING_SECOND_APPROVAL) {
            if (Objects.equals(approver, reversal.getFirstApprovedBy())) {
                return toDto(reversal);
            }
            throw new InvalidRequestException("Reversal request " + id + " already has its first approval and is "
                    + "waiting for the second, which a holder of payment-reversals:approve-multi-bill gives with "
                    + "POST /api/v1/finance/payment-reversals/web/{id}/second-approval.");
        }
        requireOpen(reversal, PaymentReversalStatus.PENDING, "approved");
        if (Objects.equals(approver, reversal.getRequestedBy())) {
            throw new InvalidRequestException("You raised " + label(reversal) + ", so you cannot approve it. "
                    + "A payment reversal is approved by someone other than the person who asked for it, with no "
                    + "exception for approving one's own documents.");
        }
        selfApprovalPolicy.checkSelfApproval(ApprovalParty.ofUser(reversal.getRequestedBy()),
                ApprovalParty.ofUser(approver), label(reversal));

        ReversiblePayment payment = confirmPayment(reversal, PaymentReversalArea.APPROVE,
                "You may not approve reversals of payment " + reversal.getPaymentNumber());
        LocalDateTime now = LocalDateTime.now();
        if (payment.touchesSeveralBills()) {
            reversal.setStatus(PaymentReversalStatus.AWAITING_SECOND_APPROVAL);
            reversal.setFirstApprovedBy(approver);
            reversal.setFirstApprovedAt(now);
            PaymentReversal saved = reversalRepository.saveAndFlush(reversal);
            log.info("Payment reversal {} on {} approved once by user {}; it touches {} bills and waits for the "
                    + "second approval", id, payment.describe(), approver, payment.billCount());
            return toDto(saved);
        }
        return execute(reversal, approver, now);
    }

    /**
     * The second approval of a reversal whose payment touches several bills, which executes it. It
     * comes from a holder of {@code payment-reversals:approve-multi-bill} who is neither the
     * requester nor the first approver; there is no break-glass exception for the requester at this
     * stage either. Idempotent under retry: a request already executed is returned as it stands.
     *
     * @throws AccessDeniedException if the caller may not give the second approval.
     * @throws InvalidRequestException if the request is not waiting for a second approval, the caller
     *         requested it or gave its first approval, or the payment can no longer be reversed.
     */
    @Transactional
    public PaymentReversalDto secondApprove(UUID id) {
        PaymentReversal reversal = lock(id);
        requireReach(reversal.getProjectId(), PaymentReversalArea.APPROVE_MULTI_BILL,
                "You may not give the second approval on reversals of payments touching several bills");
        Long approver = requireCurrentUserId();
        if (reversal.getStatus() == PaymentReversalStatus.APPROVED) {
            return toDto(reversal);
        }
        requireOpen(reversal, PaymentReversalStatus.AWAITING_SECOND_APPROVAL, "given its second approval");
        if (Objects.equals(approver, reversal.getRequestedBy())) {
            throw new InvalidRequestException("You raised " + label(reversal) + ", so you cannot give its second "
                    + "approval. A reversal touching several bills is approved twice, by two people who are not "
                    + "the requester, with no exception for approving one's own documents.");
        }
        selfApprovalPolicy.checkSelfApproval(ApprovalParty.ofUser(reversal.getRequestedBy()),
                ApprovalParty.ofUser(approver), label(reversal));
        if (Objects.equals(approver, reversal.getFirstApprovedBy())) {
            throw new InvalidRequestException(label(reversal) + " had its first approval from you. The second "
                    + "approval of a reversal touching several bills has to come from someone else.");
        }
        confirmPayment(reversal, PaymentReversalArea.APPROVE_MULTI_BILL,
                "You may not give the second approval on reversals of payments touching several bills");
        return execute(reversal, approver, LocalDateTime.now());
    }

    /**
     * Refuses an open request, keeping the refusal and its reason. Nothing moves. A pending request
     * is refused by a holder of {@code approve}; one waiting for its second approval by a holder of
     * {@code approve-multi-bill}, whose decision it then is.
     */
    @Transactional
    public PaymentReversalDto reject(UUID id, String reason) {
        PaymentReversal reversal = lock(id);
        String action = reversal.getStatus() == PaymentReversalStatus.AWAITING_SECOND_APPROVAL
                ? PaymentReversalArea.APPROVE_MULTI_BILL : PaymentReversalArea.APPROVE;
        requireReach(reversal.getProjectId(), action,
                "You may not reject this reversal of payment " + reversal.getPaymentNumber());
        if (!reversal.getStatus().isOpen()) {
            throw notOpen(reversal, "rejected");
        }
        String stated = reason == null ? null : reason.trim();
        if (stated == null || stated.isEmpty()) {
            throw new InvalidRequestException("Rejecting " + label(reversal) + " needs a reason.");
        }
        reversal.setStatus(PaymentReversalStatus.REJECTED);
        reversal.setDecidedBy(requireCurrentUserId());
        reversal.setDecidedAt(LocalDateTime.now());
        reversal.setDecisionNote(stated);
        return toDto(reversalRepository.saveAndFlush(reversal));
    }

    /** Withdraws an open request. Only the requester may, and the withdrawn row stays. */
    @Transactional
    public PaymentReversalDto cancel(UUID id) {
        PaymentReversal reversal = lock(id);
        if (!reversal.getStatus().isOpen()) {
            throw notOpen(reversal, "withdrawn");
        }
        Long caller = requireCurrentUserId();
        if (!Objects.equals(caller, reversal.getRequestedBy())) {
            throw new AccessDeniedException(label(reversal) + " can only be withdrawn by the person who raised it. "
                    + "An approver refuses it with POST /api/v1/finance/payment-reversals/web/{id}/reject.");
        }
        reversal.setStatus(PaymentReversalStatus.CANCELLED);
        reversal.setDecidedBy(caller);
        reversal.setDecidedAt(LocalDateTime.now());
        reversal.setDecisionNote("Withdrawn by the requester.");
        return toDto(reversalRepository.saveAndFlush(reversal));
    }

    /**
     * The payment as an approval decides on it: locked and read fresh, still the payment the request
     * described, within the approver's reach on the project it is on now, and still reversible.
     *
     * <p>The request keeps the project, amount and bill count it was raised on, and the approver
     * reads those. A payment that has since moved to another project, changed amount or been applied
     * to different bills is refused, because the approval would otherwise execute on figures nobody
     * asked for or checked, and could be given by someone without reach of the payment's project.
     */
    private ReversiblePayment confirmPayment(PaymentReversal reversal, String action, String refusal) {
        ReversiblePayment payment = source(reversal.getPaymentType()).lockAndDescribe(reversal.getPaymentId());
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(payment.projectId(), reversal.getProjectId())) {
            changed.add("its project");
        }
        if (payment.amount().compareTo(reversal.getAmount()) != 0) {
            changed.add("its amount");
        }
        if (payment.billCount() != reversal.getBillCount()) {
            changed.add("the number of bills it is applied to");
        }
        if (!changed.isEmpty()) {
            throw new InvalidRequestException(payment.describe() + " changed after " + label(reversal)
                    + " was raised (" + String.join(", ", changed) + "), so the request no longer describes it. "
                    + "Reject or withdraw this request and raise a new one on the payment as it stands.");
        }
        requireReach(payment.projectId(), action, refusal);
        if (payment.blocker() != null) {
            throw new InvalidRequestException(payment.blocker());
        }
        return payment;
    }

    private PaymentReversalDto execute(PaymentReversal reversal, Long approver, LocalDateTime now) {
        UUID journal = source(reversal.getPaymentType()).reverse(reversal.getPaymentId(), reversal.getReason(), approver);
        reversal.setStatus(PaymentReversalStatus.APPROVED);
        reversal.setDecidedBy(approver);
        reversal.setDecidedAt(now);
        reversal.setReversalJournalEntryId(journal);
        reversal.setDecisionNote(journal == null
                ? "Approved; the payment was taken off its bill and marked reversed."
                : "Approved; the payment's journal was countered, it was taken off its bills and marked reversed.");
        PaymentReversal saved = reversalRepository.saveAndFlush(reversal);
        log.info("Payment reversal {} executed on {} {} by user {} (journal {})", saved.getId(),
                saved.getPaymentType(), saved.getPaymentNumber(), approver, journal);
        return toDto(saved);
    }

    // ---------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------

    /** One request, if the caller may read reversals of its payment; otherwise reported missing. */
    @Transactional(readOnly = true)
    public PaymentReversalDto getById(UUID id) {
        PaymentReversal reversal = reversalRepository.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .filter(found -> reaches(found.getProjectId(), PaymentReversalArea.READ))
                .orElseThrow(() -> notFound(id));
        return toDto(reversal);
    }

    /**
     * A page of requests the caller may read, most recently raised first with the id breaking ties,
     * optionally narrowed to one status, one kind of payment or one payment. A reader limited to
     * some projects sees the requests on those projects only, and no customer receipt.
     */
    @Transactional(readOnly = true)
    public Page<PaymentReversalDto> list(int pageNo, int pageSize, PaymentReversalStatus status,
                                         PaymentReversalType paymentType, UUID paymentId) {
        PageRequest page = PageRequest.of(pageNo, pageSize,
                Sort.by(Sort.Direction.DESC, "requestedAt").and(Sort.by(Sort.Direction.DESC, "id")));
        ProjectReach reach = access.projectsReached(PaymentReversalArea.AREA, PaymentReversalArea.READ);
        if (reach == null || reach.isEmpty()) {
            return Page.empty(page);
        }
        Specification<PaymentReversal> spec = PaymentReversalRepository.inOrganization(TenantContext.getCurrentOrgId());
        if (!reach.everything()) {
            spec = spec.and((root, query, cb) -> root.get("projectId").in(reach.projectIds()));
        }
        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        if (paymentType != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("paymentType"), paymentType));
        }
        if (paymentId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("paymentId"), paymentId));
        }
        Page<PaymentReversal> rows = reversalRepository.findAll(spec, page);
        UserNameLookup names = namesFor(rows.getContent());
        Map<UUID, UUID> billIds = billIdsFor(rows.getContent());
        return rows.map(row -> mapper.toDto(row, names, billIds));
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    private ReversiblePaymentSource source(PaymentReversalType type) {
        ReversiblePaymentSource source = sources.get(type);
        if (source == null) {
            throw new InvalidRequestException(type + " payments cannot be reversed in this installation.");
        }
        return source;
    }

    /** Whether the caller holds the action on the payment's project, or across the organization for none. */
    private boolean reaches(Long projectId, String action) {
        return projectId == null
                ? access.can(PaymentReversalArea.AREA, action)
                : access.canOn(projectId, PaymentReversalArea.AREA, action);
    }

    private void requireReach(Long projectId, String action, String refusal) {
        if (!reaches(projectId, action)) {
            throw new AccessDeniedException(refusal + (projectId == null ? "." : " on its project."));
        }
    }

    private Long requireCurrentUserId() {
        Long userId = userContextService.getCurrentUserId();
        if (userId == null) {
            throw new AccessDeniedException("This session resolves to no user of the organization, so there is "
                    + "nobody to record as having asked for or decided the reversal.");
        }
        return userId;
    }

    private PaymentReversal lock(UUID id) {
        return reversalRepository.lockByIdAndOrganizationId(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(id));
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Payment reversal request with ID " + id
                + " was not found in this organization");
    }

    private static void requireOpen(PaymentReversal reversal, PaymentReversalStatus expected, String action) {
        if (reversal.getStatus() != expected) {
            throw notOpen(reversal, action);
        }
    }

    private static InvalidRequestException notOpen(PaymentReversal reversal, String action) {
        return new InvalidRequestException(label(reversal) + " is " + reversal.getStatus()
                + " and cannot be " + action + ".");
    }

    private static String label(PaymentReversal reversal) {
        return "Reversal request " + reversal.getId() + " on payment " + reversal.getPaymentNumber();
    }

    private PaymentReversalDto toDto(PaymentReversal reversal) {
        List<PaymentReversal> one = List.of(reversal);
        return mapper.toDto(reversal, namesFor(one), billIdsFor(one));
    }

    /**
     * The bill each contractor bill payment among these requests pays, in one read. Only that kind
     * pays a single bill, so the other kinds are not asked and their requests carry no bill id.
     */
    private Map<UUID, UUID> billIdsFor(Collection<PaymentReversal> reversals) {
        ReversiblePaymentSource bills = sources.get(PaymentReversalType.CONTRACT_BILL_PAYMENT);
        if (bills == null) {
            return Map.of();
        }
        List<UUID> paymentIds = reversals.stream()
                .filter(r -> r.getPaymentType() == PaymentReversalType.CONTRACT_BILL_PAYMENT)
                .map(PaymentReversal::getPaymentId)
                .distinct()
                .toList();
        return paymentIds.isEmpty() ? Map.of() : bills.billIdsOf(paymentIds);
    }

    private UserNameLookup namesFor(Collection<PaymentReversal> reversals) {
        return userNameDirectory.namesFor(reversals.stream()
                .flatMap(r -> Stream.of(r.getRequestedBy(), r.getFirstApprovedBy(), r.getDecidedBy()))
                .filter(Objects::nonNull)
                .toList());
    }
}
