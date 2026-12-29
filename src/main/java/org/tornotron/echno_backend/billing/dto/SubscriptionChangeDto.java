package org.tornotron.echno_backend.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Payload to move a subscription to a different plan.")
public record SubscriptionChangeDto(
        @Schema(description = "Code of the plan to move the subscription to.", example = "enterprise-monthly")
        @NotBlank(message = "New plan code is required")
        String newPlanCode,

        @Schema(description = "For a provider-backed subscription moving to a cycle above the RBI per-debit cap: the buyer "
                + "accepts that each debit will need them to authenticate. Ignored otherwise.", example = "false")
        boolean acceptPerChargeAfa
) {
}
