package org.tornotron.echno_backend.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import org.tornotron.echno_backend.billing.enums.BillingPeriod;

@Schema(description = "Opens a hosted checkout for the caller's organization on a plan.")
@Builder
public record CheckoutSessionCreateDto(
        @Schema(description = "Code of the plan to buy.", example = "PRO")
        @NotBlank(message = "Plan code is required")
        String planCode,

        @Schema(description = "Billing cycle; MONTHLY when omitted.", example = "MONTHLY")
        BillingPeriod billingPeriod,

        @Schema(description = "The buyer accepted that a cycle above the RBI cap needs authentication on every charge.", example = "false")
        boolean acceptPerChargeAfa
) {
}
