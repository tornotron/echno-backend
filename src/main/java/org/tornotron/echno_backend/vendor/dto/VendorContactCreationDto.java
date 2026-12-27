package org.tornotron.echno_backend.vendor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Details of a new vendor contact.")
public record VendorContactCreationDto(
        @Schema(description = "Contact's name.")
        @NotBlank(message = "contact person name is required")
        String contactPerson,

        @Schema(description = "Contact's email.")
        @NotBlank(message = "email is required")
        @Email(message = "email must be valid")
        String email,

        @Schema(description = "Contact's phone.")
        @NotBlank(message = "phone is required")
        String phone,

        @Schema(description = "Second phone number.")
        String alternatePhone,

        @Schema(description = "Whether this is the primary contact.")
        @JsonProperty("primary")
        boolean isPrimary
) {
}
