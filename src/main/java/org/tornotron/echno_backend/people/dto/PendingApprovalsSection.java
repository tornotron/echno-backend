package org.tornotron.echno_backend.people.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** Leave requests waiting for the caller's decision. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Leave requests waiting for the caller's decision, as in the approval queue.")
public record PendingApprovalsSection(
        @Schema(description = "Always GRANTED: it is the caller's own queue.", example = "GRANTED")
        SectionAccess access,
        @Schema(nullable = true, description = "Requests waiting for the caller. Zero for a caller with no employee "
                + "record.", example = "3")
        Long count) {
}
