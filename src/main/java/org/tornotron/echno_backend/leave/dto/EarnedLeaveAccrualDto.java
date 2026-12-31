package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "One month of Earned Leave accrued by days worked.")
public record EarnedLeaveAccrualDto(
        @Schema(description = "Id of the accrual entry.", example = "0b6f1c9e-4d0a-4c1e-9f3a-2f6d8a1b7c55")
        UUID id,
        @Schema(description = "Id of the employee.", example = "18")
        Long employeeId,
        @Schema(description = "Id of the Earned Leave policy.", example = "3")
        Long leavePolicyId,
        @Schema(description = "Calendar year of the month accrued.", example = "2027")
        int periodYear,
        @Schema(description = "Calendar month accrued, 1 to 12.", example = "1")
        int periodMonth,
        @Schema(description = "Days worked that month: a full day for a present day, half for a half day.", example = "21.5")
        double daysWorked,
        @Schema(description = "Rate in force when the month was posted: days credited per block.", example = "0.5")
        double accrualDays,
        @Schema(description = "Rate in force when the month was posted: days worked per block.", example = "20")
        int accrualPerDaysWorked,
        @Schema(description = "Days the month credited to the balance. Days worked short of a block count towards "
                + "the next month in the same leave year.", example = "0.5")
        double daysCredited,
        @Schema(description = "When the month was posted.")
        LocalDateTime createdAt
) {
}
