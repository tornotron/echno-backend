package org.tornotron.echno_backend.modules.workprogress.billing.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentAuthority;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentAuthorizeBlock;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentProvider;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentStatus;

@Schema(description = "One attempt to pay a bill.")
public record BillPaymentDto(
        @Schema(description = "Payment id.")
        UUID id,
        @Schema(description = "Id of the bill.")
        UUID billId,
        @Schema(description = "Rupees.")
        BigDecimal amount,
        @Schema(description = "What went onto the payable when it settled. Less than the amount when finance has a difference to reconcile.", nullable = true)
        BigDecimal appliedAmount,
        @Schema(description = "Stage of the payment.")
        BillPaymentStatus status,
        @Schema(description = "What carries the payment.")
        BillPaymentProvider provider,
        @Schema(description = "True for the test provider: no money moved.")
        boolean test,
        @Schema(description = "Bank's transaction reference, once known.", nullable = true)
        String bankReference,
        @Schema(description = "Date the money was paid.", nullable = true)
        LocalDate paidOn,
        @Schema(description = "Who it was paid to, for a provider payment.", nullable = true)
        String beneficiaryName,
        @Schema(description = "IFSC it was paid to, for a provider payment.", nullable = true)
        String beneficiaryIfsc,
        @Schema(description = "The last four digits of the account.", nullable = true)
        String beneficiaryAccountLast4,
        @Schema(description = "Note given when raising the payment.", nullable = true)
        String note,
        @Schema(description = "Why it failed or was rejected.", nullable = true)
        String failureReason,
        @Schema(description = "Why the last attempt to reach the provider got no answer. Sync tries again safely.", nullable = true)
        String lastError,
        @Schema(description = "Who raised it.", nullable = true)
        String requestedByName,
        @Schema(description = "Time the payment was raised, site time (configured zone, Asia/Kolkata by default) without offset, not UTC.")
        LocalDateTime requestedAt,
        @Schema(description = "Who authorized it, or null.", nullable = true)
        String authorizedByName,
        @Schema(description = "Time of authorization, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not authorized.", nullable = true)
        LocalDateTime authorizedAt,
        @Schema(description = "True on a payment from before the rule that someone other than the requester authorizes, when a system admin raised and authorized it.")
        boolean selfAuthorized,
        @Schema(description = "The capacity it was authorized in. Null until authorized, and on a payment authorized before this was kept.", nullable = true)
        BillPaymentAuthority authorizedAs,
        @Schema(description = "Time it settled, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not settled.", nullable = true)
        LocalDateTime settledAt,
        @Schema(description = "Whether the reader may authorize this payment now.")
        boolean readerMayAuthorize,
        @Schema(description = "On a requested payment the reader may not authorize, why not.", nullable = true)
        BillPaymentAuthorizeBlock authorizeBlock
) {}
