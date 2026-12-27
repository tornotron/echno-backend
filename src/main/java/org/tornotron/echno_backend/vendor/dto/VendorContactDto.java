package org.tornotron.echno_backend.vendor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A contact person at a vendor, as it is served. A field without {@code nullable = true} is one
 * the schema behind it makes {@code NOT NULL}; see {@code ReviewedResponseSchemas}.
 */
@Schema(description = "A contact person of a vendor.")
public record VendorContactDto(
        @Schema(description = "Contact id.")
        Long id,

        @Schema(description = "Contact's name.")
        String contactPerson,

        @Schema(description = "Contact's email.")
        String email,

        @Schema(description = "Contact's phone.")
        String phone,

        @Schema(description = "Second number for this contact. Null where only one was given.",
                nullable = true)
        String alternatePhone,

        @Schema(description = "Whether this is the primary contact.")
        @JsonProperty("primary")
        boolean isPrimary
) {
}
