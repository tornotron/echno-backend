package org.tornotron.echno_backend.billing.dto;

import lombok.extern.jackson.Jacksonized;
import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import org.tornotron.echno_backend.billing.enums.QuotaPeriod;

@Schema(description = "Payload to assign a feature to a plan, optionally with a quota.")
@Builder(toBuilder = true)
@Jacksonized
public record PlanFeatureAssignDto(
        @Schema(description = "Code of the feature to assign.", example = "report-export")
        @NotBlank(message = "Feature code is required")
        String featureCode,

        @Schema(description = "Whether the feature is enabled once assigned.", example = "true")
        Boolean enabled,

        @Schema(description = "Maximum usage allowed per quota period, for quota or metered features.", example = "500")
        Long quotaLimit,

        @Schema(description = "Period over which the quota resets.", example = "MONTHLY")
        QuotaPeriod quotaPeriod
) {
    /** Values a field takes when the payload leaves it out. An explicit null stays null. */
    public static class PlanFeatureAssignDtoBuilder {
        private Boolean enabled = true;
    }
}
