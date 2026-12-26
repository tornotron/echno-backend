package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillEventType;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;

@Schema(description = "One recent event on a bill, with the bill and project it belongs to.")
public record BillActivityDto(
        @Schema(description = "Event id.")
        UUID id,
        @Schema(description = "Id of the bill.")
        UUID billId,
        @Schema(description = "Bill number.")
        String billNumber,
        @Schema(description = "RUNNING_ACCOUNT or MILESTONE.")
        BillingModel billingModel,
        @Schema(description = "Id of the contract billed.")
        Long subContractId,
        @Schema(description = "Contract name.", nullable = true)
        String contractName,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Name of the project.", nullable = true)
        String projectName,
        @Schema(description = "Kind of event.")
        BillEventType type,
        @Schema(description = "Note recorded with the event, or null.", nullable = true)
        String note,
        @Schema(description = "Who did it, or null.", nullable = true)
        String actorName,
        @Schema(description = "UTC time of the event.")
        LocalDateTime createdAt
) {}
