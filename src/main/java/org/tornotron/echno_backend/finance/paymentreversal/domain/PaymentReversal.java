package org.tornotron.echno_backend.finance.paymentreversal.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UpdateTimestamp;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedEntity;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalStatus;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.organization.Organization;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A request to reverse a posted payment, and the record of what became of it.
 *
 * <p>One row per request, whichever kind of payment it names. The payment is referenced by kind and
 * id, the way {@code DocumentReversal} references its document. Its number, project, amount and the
 * number of bills it touches are copied when the request is raised: the number so the list reads
 * without a join per row, the project so the list can be narrowed to the projects a reader reaches,
 * and the bill count because it decides whether a second approval is needed.
 */
@Entity
@Table(name = "payment_reversal")
@Filter(name = "orgFilter", condition = "organization_id = :organizationId")
@Getter
@Setter
@NoArgsConstructor
public class PaymentReversal implements TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_type", nullable = false, length = 40)
    private PaymentReversalType paymentType;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    /** Up to 150: a contractor bill payment is named by its bill number, " / " and a 100-character bank reference. */
    @Column(name = "payment_number", nullable = false, length = 150)
    private String paymentNumber;

    /** The project the payment is charged to; null for a customer receipt, which sits on none. */
    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "bill_count", nullable = false)
    private int billCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PaymentReversalStatus status = PaymentReversalStatus.PENDING;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Column(name = "requested_by", nullable = false)
    private Long requestedBy;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    /** Who gave the first of two approvals on a multi-bill reversal. Null otherwise. */
    @Column(name = "first_approved_by")
    private Long firstApprovedBy;

    @Column(name = "first_approved_at")
    private LocalDateTime firstApprovedAt;

    /** Who executed, rejected or withdrew the request. Null while it is open. */
    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    /** The journal entry that countered the payment's own. Null until executed, and on a payment with no journal. */
    @Column(name = "reversal_journal_entry_id")
    private UUID reversalJournalEntryId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
