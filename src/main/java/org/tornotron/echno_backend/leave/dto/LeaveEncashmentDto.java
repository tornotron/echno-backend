package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.leave.enums.EncashmentStatus;

import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "A request to be paid for Earned Leave days. Approval takes the days off the balance; the "
        + "payment itself happens outside Echno.")
public record LeaveEncashmentDto(
        @Schema(description = "Id of the request.", example = "0b6f1c9e-4d0a-4c1e-9f3a-2f6d8a1b7c55")
        UUID id,
        @Schema(description = "Id of the employee whose days are encashed.", example = "18")
        Long employeeId,
        @Schema(description = "Name of that employee.", example = "Asha Menon", nullable = true)
        String employeeName,
        @Schema(description = "Id of the Earned Leave policy.", example = "3")
        Long leavePolicyId,
        @Schema(description = "Name of that policy.", example = "Earned Leave", nullable = true)
        String leavePolicyName,
        @Schema(description = "Days asked for.", example = "10")
        double days,
        @Schema(description = "Earned Leave balance available when the request was made.", example = "38.5")
        double balanceAtRequest,
        @Schema(description = "Where the request stands.", example = "PENDING")
        EncashmentStatus status,
        @Schema(description = "The employee's note.", nullable = true)
        String note,
        @Schema(description = "Id of the employee who made the request.", example = "18", nullable = true)
        Long requestedById,
        @Schema(description = "When the request was made.")
        LocalDateTime requestedAt,
        @Schema(description = "Id of the employee who approved, rejected or cancelled it.", example = "2", nullable = true)
        Long decidedById,
        @Schema(description = "When it was approved, rejected or cancelled.", nullable = true)
        LocalDateTime decidedAt,
        @Schema(description = "The decider's note.", nullable = true)
        String decisionNote,
        @Schema(description = "Id of the ENCASHMENT ledger row an approval wrote.", example = "512", nullable = true)
        Long leaveTransactionId
) {
}
