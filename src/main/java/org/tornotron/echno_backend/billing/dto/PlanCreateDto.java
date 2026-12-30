package org.tornotron.echno_backend.billing.dto;

import lombok.extern.jackson.Jacksonized;
import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

@Schema(description = "Payload to create or update a billing plan.")
@Builder(toBuilder = true)
@Jacksonized
public record PlanCreateDto(
        @Schema(description = "Unique code identifying the plan.", example = "professional-monthly")
        @NotBlank(message = "Plan code is required")
        @Size(max = 50, message = "Plan code must not exceed 50 characters")
        String code,

        @Schema(description = "Display name of the plan.", example = "Professional")
        @NotBlank(message = "Plan name is required")
        String name,

        @Schema(description = "Longer description shown on the pricing page.", example = "For growing teams managing multiple active sites.")
        String description,

        @Schema(description = "Price charged per month, in the plan currency.", example = "4999.00")
        @NotNull(message = "Monthly price is required")
        BigDecimal monthlyPrice,

        @Schema(description = "Price charged per year, in the plan currency, when billed annually.", example = "49990.00")
        BigDecimal annualPrice,

        @Schema(description = "ISO 4217 currency code for the plan prices.", example = "INR")
        @Size(max = 3, message = "Currency code must be 3 characters")
        String currency,

        @Schema(description = "Whether the plan is shown on the public pricing page.", example = "true")
        Boolean isPublic,

        @Schema(description = "Number of trial days granted on first subscription.", example = "14")
        Integer trialDays,

        @Schema(description = "Maximum number of users allowed under this plan, or null for unlimited.", example = "25")
        Integer maxUsers,

        @Schema(description = "Display order relative to other plans, ascending.", example = "2")
        Integer sortOrder
) {
    /** Values a field takes when the payload leaves it out. An explicit null stays null. */
    public static class PlanCreateDtoBuilder {
        private String currency = "INR";
        private Boolean isPublic = true;
        private Integer trialDays = 0;
        private Integer sortOrder = 0;
    }
}
