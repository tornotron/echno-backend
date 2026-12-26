package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;

@Schema(description = "One contract on the billing home page: its billing model, what is certified so far and its open bill.")
public record ContractBillingSummaryDto(
        @Schema(description = "Id of the contract.")
        Long subContractId,
        @Schema(description = "The contract's own reference.", nullable = true)
        String contractRef,
        @Schema(description = "Contract name.")
        String contractName,
        @Schema(description = "Contractor's name.")
        String contractorName,
        @Schema(description = "Id of the project.", nullable = true)
        Long projectId,
        @Schema(description = "Name of the project.", nullable = true)
        String projectName,
        @Schema(description = "Contract value, in rupees.", nullable = true)
        BigDecimal contractValue,
        @Schema(description = "Contract status.", nullable = true)
        String contractStatus,
        @Schema(description = "Fixed by the first bill; null while billing has not started.", nullable = true)
        BillingModel billingModel,
        @Schema(description = "Bills other than cancelled ones.")
        int billCount,
        @Schema(description = "Number of approved bills.")
        int approvedBillCount,
        @Schema(description = "Gross certified on certified and approved bills, in rupees.")
        BigDecimal certifiedToDate,
        @Schema(description = "Net payable of approved bills, in rupees.")
        BigDecimal netApprovedToDate,
        @Schema(description = "certifiedToDate as a percent of the contract value.", nullable = true)
        BigDecimal billedPercent,
        @Schema(description = "The bill still in progress, if any.", nullable = true)
        BillSummaryDto openBill,
        @Schema(description = "Time a bill was last approved, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if none has been.", nullable = true)
        LocalDateTime lastApprovedAt,
        @Schema(description = "Paid against approved bills' payables, in rupees.")
        BigDecimal paidToDate,
        @Schema(description = "Still due on approved bills' payables, in rupees.")
        BigDecimal amountDue
) {}
