package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What a manual run of the Earned Leave accrual posted.")
public record EarnedLeaveAccrualRunDto(
        @Schema(description = "Employee-months posted by this run. Zero when every closed month was already posted.",
                example = "12")
        int monthsPosted
) {
}
