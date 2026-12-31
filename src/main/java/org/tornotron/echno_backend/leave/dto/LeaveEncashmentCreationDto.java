package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Ask to encash Earned Leave days. Allowed once the Earned Leave balance has reached the "
        + "organization's threshold.")
public record LeaveEncashmentCreationDto(
        @Schema(description = "Id of the employee whose days are encashed.", example = "18")
        @NotNull(message = "employeeId is required")
        Long employeeId,

        @Schema(description = "Days to encash, in half-day steps.", example = "10")
        @NotNull(message = "days is required")
        @DecimalMin(value = "0.5", message = "days must be at least 0.5")
        @DecimalMax(value = "1000", message = "days must be at most 1000")
        Double days,

        @Schema(description = "A note for the approver.", nullable = true)
        @Size(max = 500, message = "note must not exceed 500 characters")
        String note
) {
}
