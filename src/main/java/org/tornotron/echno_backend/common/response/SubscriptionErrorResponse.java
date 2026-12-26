package org.tornotron.echno_backend.common.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@Schema(description = "Refusal because the organization's subscription does not cover the feature.")
public class SubscriptionErrorResponse {
    @Schema(description = "Short error name.")
    private String error;
    @Schema(description = "Why the request was refused.")
    private String message;
    @Schema(description = "Extra values about the refusal.")
    private Map<String , Object> details;
    @Schema(description = "UTC instant of the refusal.")
    private Instant timestamp;
    @Schema(description = "Request path.")
    private String path;
}
