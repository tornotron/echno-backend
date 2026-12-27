package org.tornotron.echno_backend.subcontract.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A subcontract with the contractor, terms, milestones and ratings.")
public record SubContractDto(
        @Schema(description = "Subcontract id.", example = "18")
        Long id,

        @Schema(description = "Human-readable contract reference.", example = "SC-2026-0011")
        String contractId,

        @Schema(description = "Name of the contract.", example = "Structural steel fabrication, Block C")
        String contractName,

        @Schema(description = "Description of the work covered by the contract.", example = "Fabrication and erection of structural steel for Block C, ground plus four floors")
        String workDescription,

        @Schema(description = "Detailed scope of work.", example = "Includes shop drawings, fabrication, transport and site erection; excludes painting")
        String scopeOfWork,

        @Schema(description = "Name of the contracting firm or individual.", example = "Muthoot Structural Contractors")
        String contractorName,

        @Schema(description = "Contact person at the contractor.", example = "Sunil Muthoot")
        String contractorContactPerson,

        @Schema(description = "Contractor's phone number.", example = "9847098470")
        String contractorPhone,

        @Schema(description = "Contractor's email address.", example = "sunil@muthootstructural.in")
        String contractorEmail,

        @Schema(description = "Contractor's registered address.", example = "Industrial Estate, Kalamassery, Kochi")
        String contractorAddress,

        @Schema(description = "Contractor's GST registration number.", example = "32AAECM1234F1Z5")
        String contractorGst,

        @Schema(description = "Contractor's PAN.", example = "AAECM1234F")
        String contractorPan,

        @Schema(description = "Contractor's trade or work license number.", example = "KL/STL/2024/0087")
        String contractorLicense,

        @Schema(description = "Commercial basis of the subcontract.", example = "lumpsum",
                allowableValues = {"lumpsum", "itemRate", "timeAndMaterial", "costPlus", "unitPrice"})
        String type,

        @Schema(description = "Lifecycle status of the subcontract.", example = "active",
                allowableValues = {"draft", "active", "onHold", "completed", "terminated", "expired"})
        String status,

        @Schema(description = "Total contract value in INR.", example = "3200000.00")
        BigDecimal contractValue,

        @Schema(description = "Currency code for the contract value.", example = "INR")
        String currency,

        @Schema(description = "Mobilization advance paid upfront, in INR.", example = "320000.00")
        BigDecimal mobilizationAdvance,

        @Schema(description = "Retention percentage held back from each payment.", example = "5.00")
        BigDecimal retentionPercentage,

        @Schema(description = "Total amount paid to the contractor so far, in INR.", example = "1200000.00")
        BigDecimal totalPaid,

        @Schema(description = "Total amount still due to the contractor, in INR.", example = "2000000.00")
        BigDecimal totalDue,

        @Schema(description = "How the subcontract is paid.", example = "milestone",
                allowableValues = {"milestone", "monthly", "completion", "custom"})
        String paymentTerms,

        @Schema(description = "How far payment has got, derived from the contract value, the amount paid "
                + "and the end date: fullyPaid once the amount paid reaches a positive contract value, "
                + "overdue when the end date has passed short of that, otherwise notStarted or inProgress.",
                example = "inProgress",
                allowableValues = {"notStarted", "inProgress", "fullyPaid", "overdue"})
        String paymentStatus,

        @Schema(description = "Contract start date.", example = "2026-01-15")
        LocalDate startDate,

        @Schema(description = "Contract end date.", example = "2026-06-30")
        LocalDate endDate,

        @Schema(description = "Actual completion date, once finished.", example = "2026-07-05")
        LocalDate actualCompletionDate,

        @Schema(description = "Percentage of work completed.", example = "45.00")
        BigDecimal completionPercentage,

        @Schema(description = "Id of the project this subcontract belongs to.", example = "3")
        Long projectId,

        @Schema(description = "Name of the project.", example = "Riverside Towers Phase 2")
        String projectName,

        @Schema(description = "Quality rating out of 5.", example = "4.20")
        BigDecimal qualityRating,

        @Schema(description = "Timeliness rating out of 5.", example = "3.80")
        BigDecimal timelinessRating,

        @Schema(description = "Safety rating out of 5.", example = "4.50")
        BigDecimal safetyRating,

        @Schema(description = "Overall rating out of 5.", example = "4.20")
        BigDecimal overallRating,

        @Schema(description = "Name of the insurance provider covering the work.", example = "New India Assurance")
        String insuranceProvider,

        @Schema(description = "Insurance policy number.", example = "NIA-CAR-2026-44210")
        String insurancePolicyNumber,

        @Schema(description = "Insurance expiry date.", example = "2026-12-31")
        LocalDate insuranceExpiry,

        @Schema(description = "Contractor's bank name for payments.", example = "Federal Bank")
        String bankName,

        @Schema(description = "Contractor's bank account number.", example = "15920100012345")
        String bankAccountNumber,

        @Schema(description = "Contractor's bank IFSC code.", example = "FDRL0001592")
        String bankIfsc,

        @Schema(description = "Id of the employee supervising the contract on site.", example = "9")
        Long supervisorId,

        @Schema(description = "Id of the employee handling the contract's payments.", example = "11")
        Long accountManagerId,

        @Schema(description = "Penalty clause for delay or non-performance.", example = "0.5 percent of contract value per week of delay, capped at 5 percent")
        String penaltyClause,

        @Schema(description = "Warranty or defect liability period.", example = "12 months from completion")
        String warrantyPeriod,

        @Schema(description = "Free-text notes.", example = "Contractor previously worked on Phase 1 tower")
        String notes,

        @Schema(description = "Id of the owning organization.", example = "1")
        Long organizationId,

        @Schema(description = "Payment milestones for the contract.")
        List<ContractMilestoneDto> milestones,

        @Schema(description = "Timestamp the subcontract was created.", example = "2026-01-15T09:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp the subcontract was last updated.", example = "2026-03-02T14:20:00")
        LocalDateTime updatedAt
) {
}
