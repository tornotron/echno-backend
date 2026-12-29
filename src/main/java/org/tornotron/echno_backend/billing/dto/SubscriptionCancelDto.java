package org.tornotron.echno_backend.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Payload to cancel a subscription.")
public record SubscriptionCancelDto(
        @Schema(description = "If true, cancel now; if false, cancel at the end of the current billing period.", example = "false")
        boolean immediate,

        @Schema(description = "Optional free-text reason for the cancellation.", example = "Switching to annual billing")
        String reason
) {
}
