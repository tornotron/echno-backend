package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "A note with an approval, rejection or cancellation of an encashment request.")
public record LeaveEncashmentDecisionDto(
        @Schema(description = "The note.", nullable = true)
        @Size(max = 500, message = "note must not exceed 500 characters")
        String note
) {
}
