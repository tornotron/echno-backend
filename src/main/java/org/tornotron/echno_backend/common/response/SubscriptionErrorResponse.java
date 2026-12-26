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
    private String error;
    private String message;
    private Map<String , Object> details;
    private Instant timestamp;
    private String path;
}
