package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.Getter;

@Data
@Schema(description = "Details of a new vendor bank account.")
public class VendorBankAccountCreationDto {

    @Schema(description = "Bank name.")
    @NotBlank(message = "bank name is required")
    private String bankName;

    @Schema(description = "Bank account number.")
    @NotBlank(message = "account number is required")
    private String accountNumber;

    @Schema(description = "IFSC of the branch.")
    private String ifscCode;
    @Schema(description = "Name on the account.")
    private String accountHolderName;
    @Schema(description = "SWIFT code, for foreign transfers.")
    private String swift;

    @Getter(onMethod_ = @Schema(description = "Whether this is the default account."))
    private boolean isDefault = false;
}
