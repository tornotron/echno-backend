package org.tornotron.echno_backend.vendor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Details of a new vendor bank account.")
public record VendorBankAccountCreationDto(
        @Schema(description = "Bank name.")
        @NotBlank(message = "bank name is required")
        String bankName,

        @Schema(description = "Bank account number.")
        @NotBlank(message = "account number is required")
        String accountNumber,

        @Schema(description = "IFSC of the branch.")
        String ifscCode,

        @Schema(description = "Name on the account.")
        String accountHolderName,

        @Schema(description = "SWIFT code, for foreign transfers.")
        String swift,

        @Schema(description = "Whether this is the default account.")
        @JsonProperty("default")
        boolean isDefault
) {
}
