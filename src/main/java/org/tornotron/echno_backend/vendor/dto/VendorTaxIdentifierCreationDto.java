package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Details of a new vendor tax registration.")
public record VendorTaxIdentifierCreationDto(
        @Schema(description = "GST, PAN, VAT, TAX_ID, TAN, TIN, CIN or OTHER.")
        @NotNull(message = "tax identifier type is required")
        String type,

        @Schema(description = "Registration number.")
        @NotBlank(message = "tax identifier value is required")
        String value
) {
}
