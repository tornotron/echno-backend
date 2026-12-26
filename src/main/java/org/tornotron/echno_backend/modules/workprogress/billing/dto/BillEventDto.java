package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillEventType;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillStatus;

@Schema(description = "One entry on a bill's timeline.")
public record BillEventDto(
        @Schema(description = "Event id.")
        UUID id,
        @Schema(description = "Kind of event.")
        BillEventType type,
        @Schema(description = "Bill status before, or null.", nullable = true)
        BillStatus fromStatus,
        @Schema(description = "Bill status after, or null.", nullable = true)
        BillStatus toStatus,
        @Schema(description = "Note recorded with the event, or null.", nullable = true)
        String note,
        @Schema(description = "Who did it, or null.", nullable = true)
        String actorName,
        @Schema(description = "UTC time of the event.")
        LocalDateTime createdAt
) {}
