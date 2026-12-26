package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "A contract milestone as billing sees it: its value, how much of it is certified, and its requirements.")
public record BillingMilestoneDto(
        @Schema(description = "Milestone id.")
        Long id,
        @Schema(description = "Milestone name.")
        String name,
        @Schema(description = "Free-text description.", nullable = true)
        String description,
        @Schema(description = "Planned date, or null.", nullable = true)
        LocalDate targetDate,
        @Schema(description = "Date the milestone was completed, or null.", nullable = true)
        LocalDate completionDate,
        @Schema(description = "Milestone status.", nullable = true)
        String status,
        @Schema(description = "Percent of the contract value it pays.", nullable = true)
        BigDecimal paymentPercentage,
        @Schema(description = "The milestone amount, or its payment percentage of the contract value; null when neither is recorded.", nullable = true)
        BigDecimal value,
        @Schema(description = "Percent of the milestone certified on certified and approved bills.")
        BigDecimal certifiedPercent,
        @Schema(description = "What it needs before certification.")
        List<MilestoneRequirementDto> requirements
) {}
