package org.tornotron.echno_backend.modules.workprogress.billing.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillPaymentState;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentProvider;

@Schema(description = "A bill's payments and what is left to pay. The figures are the payable's, so a payment recorded in Finance shows here too.")
public record BillPaymentsDto(
        @Schema(description = "Id of the bill.")
        UUID billId,
        @Schema(description = "Bill number.")
        String billNumber,
        @Schema(description = "What would carry a new payment. MANUAL means a person pays from the bank and records the reference.")
        BillPaymentProvider provider,
        @Schema(description = "Finance payable of the bill, or null.", nullable = true)
        Long payableId,
        @Schema(description = "Rupees; null until the bill is approved with something payable.", nullable = true)
        BigDecimal amountRecorded,
        @Schema(description = "Rupees already paid on the payable.", nullable = true)
        BigDecimal amountPaid,
        @Schema(description = "Rupees still due on the payable.", nullable = true)
        BigDecimal amountDue,
        @Schema(description = "How far the bill has been paid.", nullable = true)
        BillPaymentState paymentState,
        @Schema(description = "True while a payment on this bill has not ended. A bill has one at a time.")
        boolean inFlight,
        @Schema(description = "Whether the contract has the account number and IFSC a provider needs.")
        boolean beneficiaryReady,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "The employee the project names as its payment authorizer; null when it names none.", nullable = true)
        Long authorizerEmployeeId,
        @Schema(description = "Name of the project's payment authorizer, or null.", nullable = true)
        String authorizerName,
        @Schema(description = "False when the employee named is no longer active, which leaves the project without one.")
        boolean authorizerActive,
        @Schema(description = "Whether the reader holds the payment authority on this project: authorizes, rejects, records and checks payments, though never one they raised.")
        boolean readerIsAuthorizer,
        @Schema(description = "Newest first.")
        List<BillPaymentDto> payments
) {}
