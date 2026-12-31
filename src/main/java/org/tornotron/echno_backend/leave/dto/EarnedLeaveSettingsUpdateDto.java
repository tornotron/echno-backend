package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@Schema(description = "The organization's Earned Leave rules, saved whole.")
public record EarnedLeaveSettingsUpdateDto(
        @Schema(description = "Id of the leave policy that is the organization's Earned Leave. Required while "
                + "accrual or encashment is on.", example = "3", nullable = true)
        Long leavePolicyId,

        @Schema(description = "Whether the Earned Leave accrues by days worked.", example = "true")
        @NotNull(message = "accrualEnabled is required")
        Boolean accrualEnabled,

        @Schema(description = "Days credited for each block of accrualPerDaysWorked days worked.", example = "0.5")
        @NotNull(message = "accrualDays is required")
        @DecimalMin(value = "0.25", message = "accrualDays must be at least 0.25")
        @DecimalMax(value = "31", message = "accrualDays must be at most 31")
        Double accrualDays,

        @Schema(description = "Days worked that earn accrualDays.", example = "20")
        @NotNull(message = "accrualPerDaysWorked is required")
        @Min(value = 1, message = "accrualPerDaysWorked must be at least 1")
        @Max(value = 366, message = "accrualPerDaysWorked must be at most 366")
        Integer accrualPerDaysWorked,

        @Schema(description = "Whether employees can ask to encash Earned Leave.", example = "true")
        @NotNull(message = "encashmentEnabled is required")
        Boolean encashmentEnabled,

        @Schema(description = "Earned Leave balance an employee must hold before asking for encashment.", example = "36")
        @NotNull(message = "encashmentThreshold is required")
        @DecimalMin(value = "0", message = "encashmentThreshold must not be negative")
        @DecimalMax(value = "1000", message = "encashmentThreshold must be at most 1000")
        Double encashmentThreshold,

        @Schema(description = "Most days one encashment request may ask for, in half-day steps. Null for no cap.",
                example = "10", nullable = true)
        @DecimalMin(value = "0.5", message = "encashmentMaxDaysPerRequest must be at least 0.5")
        @DecimalMax(value = "1000", message = "encashmentMaxDaysPerRequest must be at most 1000")
        Double encashmentMaxDaysPerRequest
) {
}
