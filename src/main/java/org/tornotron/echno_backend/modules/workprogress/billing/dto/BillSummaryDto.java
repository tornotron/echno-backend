package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillPaymentState;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillStatus;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;

@Schema(description = "A bill as a row in a list.")
public record BillSummaryDto(
        @Schema(description = "Bill id.")
        UUID id,
        @Schema(description = "Id of the contract billed.")
        Long subContractId,
        @Schema(description = "Contract name.")
        String contractName,
        @Schema(description = "Contractor's name.")
        String contractorName,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Name of the project.", nullable = true)
        String projectName,
        @Schema(description = "Bill number.")
        String billNumber,
        @Schema(description = "RUNNING_ACCOUNT or MILESTONE.")
        BillingModel billingModel,
        @Schema(description = "Stage of the bill in its approval flow.")
        BillStatus status,
        @Schema(description = "First day of the billing period.", nullable = true)
        LocalDate periodFrom,
        @Schema(description = "Last day of the billing period.", nullable = true)
        LocalDate periodTo,
        @Schema(description = "Milestone billed, for a milestone bill.", nullable = true)
        Long contractMilestoneId,
        @Schema(description = "Name of the milestone billed.", nullable = true)
        String milestoneName,
        @Schema(description = "The amount claimed, in rupees.")
        BigDecimal grossClaimed,
        @Schema(description = "The gross certified, once the bill is certified.", nullable = true)
        BigDecimal grossCertified,
        @Schema(description = "The net payable, once the bill is certified.", nullable = true)
        BigDecimal netPayable,
        @Schema(description = "Time of submission, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not submitted.", nullable = true)
        LocalDateTime submittedAt,
        @Schema(description = "Time of approval, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not approved.", nullable = true)
        LocalDateTime approvedAt,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "Paid against the bill's payable, in rupees, once approved.", nullable = true)
        BigDecimal amountPaid,
        @Schema(description = "Still due on the bill's payable, in rupees, once approved.", nullable = true)
        BigDecimal amountDue,
        @Schema(description = "How far the bill has been paid, once approved.", nullable = true)
        BillPaymentState paymentState
) {}
