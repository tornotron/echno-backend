package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "An organization's Earned Leave rules: the policy that is its Earned Leave, accrual by "
        + "days worked, and encashment. An organization that never saved its own reads the defaults.")
public record EarnedLeaveSettingsDto(
        @Schema(description = "Id of the leave policy that is the organization's Earned Leave. Null until one is chosen.",
                example = "3", nullable = true)
        Long leavePolicyId,

        @Schema(description = "Name of that leave policy.", example = "Earned Leave", nullable = true)
        String leavePolicyName,

        @Schema(description = "Whether the Earned Leave accrues by days worked. While on, the policy's own monthly "
                + "accrual stops and each closed month is credited by the accrual job.", example = "true")
        boolean accrualEnabled,

        @Schema(description = "Days credited for each block of accrualPerDaysWorked days worked.", example = "0.5")
        double accrualDays,

        @Schema(description = "Days worked that earn accrualDays.", example = "20")
        int accrualPerDaysWorked,

        @Schema(description = "First month accrued by days worked. Months before it accrued by the policy's own rule.",
                example = "2027-01-01", nullable = true)
        LocalDate accrualFrom,

        @Schema(description = "Whether employees can ask to encash Earned Leave.", example = "true")
        boolean encashmentEnabled,

        @Schema(description = "Earned Leave balance an employee must hold before asking for encashment.", example = "36")
        double encashmentThreshold,

        @Schema(description = "Most days one encashment request may ask for. Null: up to the balance the employee "
                + "can draw on.", example = "10", nullable = true)
        Double encashmentMaxDaysPerRequest
) {
}
