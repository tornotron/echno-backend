package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

@Schema(description = "Details of new vendor payment terms.")
public record VendorPaymentTermsCreationDto(
        @NotNull(message = "payment terms type is required")
        @Schema(description = "Credit period agreed with the vendor.", example = "NET30",
                allowableValues = {"IMMEDIATE", "NET15", "NET20", "NET30", "NET60", "NET90"})
        String paymentTerms,

        @Schema(description = "Credit limit, in rupees.")
        BigDecimal creditLimit,

        @Schema(description = "Credit period in days.")
        Integer creditDays
) {
}
