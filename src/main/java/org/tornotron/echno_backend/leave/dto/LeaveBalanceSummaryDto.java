package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "An employee's leave balances across all policies for one year, with totals.")
public record LeaveBalanceSummaryDto(
        @Schema(description = "Id of the employee this summary belongs to.", example = "18")
        Long employeeId,

        @Schema(description = "Name of the employee this summary belongs to.", example = "Ravi Kumar")
        String employeeName,

        @Schema(description = "Requested ending year, or the calendar year of a current summary. Each balance has its own ending year.", example = "2026")
        Integer year,

        @Schema(description = "Per-policy balances making up this summary.")
        List<LeaveBalanceDto> balances,

        @Schema(description = "Total days available across all policies.", example = "14.5")
        Double totalAvailable,

        @Schema(description = "Total days used across all policies.", example = "6.0")
        Double totalUsed,

        @Schema(description = "Total days pending across all policies.", example = "1.0")
        Double totalPending
) {
}
