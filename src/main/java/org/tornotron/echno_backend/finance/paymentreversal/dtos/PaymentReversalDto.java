package org.tornotron.echno_backend.finance.paymentreversal.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalStatus;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "A request to reverse a posted payment, with the approvals and decision taken on it.")
public record PaymentReversalDto(
        @Schema(description = "Id of the reversal request.", example = "5f0c2b1e-8d3a-4c7b-9e1f-2a3b4c5d6e7f")
        UUID id,

        @Schema(description = "Id of the owning organization.", example = "1")
        Long organizationId,

        @Schema(description = "The kind of payment the request names.", example = "CUSTOMER_RECEIPT")
        PaymentReversalType paymentType,

        @Schema(description = "Id of that payment.", example = "7c9e6679-7425-40de-944b-e07fc1f90ae7")
        UUID paymentId,

        @Schema(description = "The payment's number as it was when the request was raised.", example = "PMT-2026-0031")
        String paymentNumber,

        @Schema(description = "Project the payment is charged to. Null for a customer receipt, which sits on no project.",
                example = "12", nullable = true)
        Long projectId,

        @Schema(description = "Amount the reversal takes back.", example = "20000.00")
        BigDecimal amount,

        @Schema(description = "How many bills the payment is applied to.", example = "2")
        int billCount,

        @Schema(description = "Whether the reversal needs a second approval, because it touches more than one bill.",
                example = "true")
        boolean needsSecondApproval,

        @Schema(description = "Where the request stands.", example = "PENDING")
        PaymentReversalStatus status,

        @Schema(description = "Why the reversal was asked for.", example = "Cheque returned unpaid by the bank")
        String reason,

        @Schema(description = "Id of the user who asked for it.", example = "7")
        Long requestedBy,

        @Schema(description = "Display name of the requester.", example = "Ravi Kumar")
        String requestedByName,

        @Schema(description = "When the request was raised.", example = "2026-12-30T10:15:00")
        LocalDateTime requestedAt,

        @Schema(description = "Id of the user who gave the first of two approvals. Null unless a second approval "
                + "is needed and the first has been given.", example = "3", nullable = true)
        Long firstApprovedBy,

        @Schema(description = "Display name of the first approver. Null when there is none.", example = "Meera N",
                nullable = true)
        String firstApprovedByName,

        @Schema(description = "When the first approval was given. Null when there is none.",
                example = "2026-12-30T11:00:00", nullable = true)
        LocalDateTime firstApprovedAt,

        @Schema(description = "Id of the user who executed, rejected or withdrew the request. Null while it is open.",
                example = "4", nullable = true)
        Long decidedBy,

        @Schema(description = "Display name of the decider. Null while the request is open.", example = "Anand R",
                nullable = true)
        String decidedByName,

        @Schema(description = "When the decision was taken. Null while the request is open.",
                example = "2026-12-30T12:00:00", nullable = true)
        LocalDateTime decidedAt,

        @Schema(description = "The reason on a rejection, or a note on the other decisions. Null while the request "
                + "is open.", example = "Reversed; the bank returned the cheque", nullable = true)
        String decisionNote,

        @Schema(description = "Journal entry that countered the payment's own. Null until executed, and on a payment "
                + "with no journal.", example = "9b2f1c44-7a1e-4e2b-9f0a-2c8d5e6f7a10", nullable = true)
        UUID reversalJournalEntryId,

        @Schema(description = "When the request row was created.", example = "2026-12-30T10:15:00")
        LocalDateTime createdAt,

        @Schema(description = "When the request row was last written.", example = "2026-12-30T12:00:00")
        LocalDateTime updatedAt,

        @Schema(description = "The contractor bill a CONTRACT_BILL_PAYMENT pays, for a link to the bill. Null "
                + "for the other kinds of payment, which name no single bill.",
                example = "2c4e6a8b-1d3f-4a5b-8c7d-9e0f1a2b3c4d", nullable = true)
        UUID billId
) {
}
