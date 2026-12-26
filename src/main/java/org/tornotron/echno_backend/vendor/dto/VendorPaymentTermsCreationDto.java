package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "Details of new vendor payment terms.")
public class VendorPaymentTermsCreationDto {

    @NotNull(message = "payment terms type is required")
    @Schema(description = "Credit period agreed with the vendor.", example = "NET30",
            allowableValues = {"IMMEDIATE", "NET15", "NET20", "NET30", "NET60", "NET90"})
    private String paymentTerms;

    @Schema(description = "Credit limit, in rupees.")
    private BigDecimal creditLimit;
    @Schema(description = "Credit period in days.")
    private Integer creditDays;
}
