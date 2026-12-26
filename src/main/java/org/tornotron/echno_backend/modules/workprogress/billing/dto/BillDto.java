package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillPaymentState;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillStatus;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;

@Schema(description = "A running account or milestone bill with its lines, adjustments and the running account worked out. Before certification the totals are worked out on read; from certification on they are as frozen.")
public record BillDto(
        @Schema(description = "Bill id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Name of the project.", nullable = true)
        String projectName,
        @Schema(description = "Id of the contract billed.")
        Long subContractId,
        @Schema(description = "Contract reference, or null.", nullable = true)
        String contractRef,
        @Schema(description = "Contract name.")
        String contractName,
        @Schema(description = "Contractor's name.")
        String contractorName,
        @Schema(description = "Contract value in rupees, or null.", nullable = true)
        BigDecimal contractValue,
        @Schema(description = "RUNNING_ACCOUNT or MILESTONE.")
        BillingModel billingModel,
        @Schema(description = "Bill number.")
        String billNumber,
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
        @Schema(description = "Target date of the milestone.", nullable = true)
        LocalDate milestoneTargetDate,
        @Schema(description = "The milestone value, in rupees.", nullable = true)
        BigDecimal milestoneValue,
        @Schema(description = "Percent of the milestone certified on earlier bills.", nullable = true)
        BigDecimal milestoneCertifiedBeforePercent,
        @Schema(description = "Milestone bill: percent of the milestone value claimed.", nullable = true)
        BigDecimal claimedPercent,
        @Schema(description = "Milestone bill: percent of the milestone value accepted.", nullable = true)
        BigDecimal certifiedPercent,
        @Schema(description = "The contractor's own bill or invoice number.", nullable = true)
        String contractorReference,
        @Schema(description = "Where the work billed was done.", nullable = true)
        String location,
        @Schema(description = "Date of the joint measurement.", nullable = true)
        LocalDate measurementDate,
        @Schema(description = "Engineer who measured.", nullable = true)
        String measuredBy,
        @Schema(description = "Client's representative at the measurement.", nullable = true)
        String clientRepresentative,
        @Schema(description = "Free-text remarks.", nullable = true)
        String remarks,
        @Schema(description = "Why the bill was last returned for correction.", nullable = true)
        String returnReason,
        @Schema(description = "BOQ lines of a running account bill.")
        List<BillLineDto> lines,
        @Schema(description = "The requirements of the milestone, for a milestone bill.")
        List<MilestoneRequirementDto> requirements,
        @Schema(description = "Additions and deductions on the bill.")
        List<BillAdjustmentDto> adjustments,
        @Schema(description = "The amount claimed, in rupees.")
        BigDecimal grossClaimed,
        @Schema(description = "The gross for this bill: accepted where measured, claimed otherwise; as certified once certified.")
        BigDecimal grossAmount,
        @Schema(description = "Sum of the additions, in rupees.")
        BigDecimal additionsTotal,
        @Schema(description = "Sum of the deductions, in rupees.")
        BigDecimal deductionsTotal,
        @Schema(description = "Gross plus additions less deductions, in rupees.")
        BigDecimal netPayable,
        @Schema(description = "Gross certified on the contract's earlier bills, in rupees.")
        BigDecimal previousCertified,
        @Schema(description = "Previous certified plus this bill's gross, in rupees.")
        BigDecimal cumulativeCertified,
        @Schema(description = "True once the bill is certified and its figures are frozen.")
        boolean amountsFinal,
        @Schema(description = "Who prepared the bill.", nullable = true)
        String preparedByName,
        @Schema(description = "Who submitted it, or null.", nullable = true)
        String submittedByName,
        @Schema(description = "Time of submission, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not submitted.", nullable = true)
        LocalDateTime submittedAt,
        @Schema(description = "Who verified it, or null.", nullable = true)
        String verifiedByName,
        @Schema(description = "Time of verification, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not verified.", nullable = true)
        LocalDateTime verifiedAt,
        @Schema(description = "Who certified it, or null.", nullable = true)
        String certifiedByName,
        @Schema(description = "Time of certification, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not certified.", nullable = true)
        LocalDateTime certifiedAt,
        @Schema(description = "Who approved it, or null.", nullable = true)
        String approvedByName,
        @Schema(description = "Time of approval, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if not approved.", nullable = true)
        LocalDateTime approvedAt,
        @Schema(description = "True when the approver also certified the bill, under the system-admin role.")
        boolean selfApproved,
        @Schema(description = "The payable handed to finance on approval.", nullable = true)
        Long payableId,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt,
        @Schema(description = "Paid against the bill's payable, in rupees, once approved.", nullable = true)
        BigDecimal amountPaid,
        @Schema(description = "Still due on the bill's payable, in rupees, once approved.", nullable = true)
        BigDecimal amountDue,
        @Schema(description = "How far the bill has been paid, once approved.", nullable = true)
        BillPaymentState paymentState
) {}
