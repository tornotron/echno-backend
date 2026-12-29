package org.tornotron.echno_backend.subcontract.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "A payment milestone within a subcontract.")
public record ContractMilestoneDto(
        @Schema(description = "Milestone id.", example = "51")
        Long id,

        @Schema(description = "Name of the milestone.", example = "Ground floor slab casting")
        String name,

        @Schema(description = "Description of the work due at this milestone.", example = "Shuttering, reinforcement and concreting of the ground floor slab")
        String description,

        @Schema(description = "Planned completion date.", example = "2026-03-15")
        LocalDate targetDate,

        @Schema(description = "Actual completion date, once reached.", example = "2026-03-20")
        LocalDate completionDate,

        @Schema(description = "Percentage of the contract value released at this milestone.", example = "20.00")
        BigDecimal paymentPercentage,

        @Schema(description = "Payment amount for this milestone in INR.", example = "640000.00")
        BigDecimal amount,

        @Schema(description = "Status of the milestone.", example = "PENDING")
        String status,

        @Schema(description = "Id of the schedule milestone (WBS element) this payment milestone points at. It must be on the contract's project. Null when not linked.", example = "118", nullable = true)
        Long wbsElementId
) {
}
