package org.tornotron.echno_backend.vendor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A vendor bank account, as it is served. A field without {@code nullable = true} is one the
 * schema behind it makes {@code NOT NULL}; see {@code ReviewedResponseSchemas}.
 */
@Schema(description = "A vendor's bank account.")
public record VendorBankAccountDto(
        @Schema(description = "Bank account id.")
        Long id,

        @Schema(description = "Bank name.")
        String bankName,

        @Schema(description = "Bank account number.")
        String accountNumber,

        @Schema(description = "IFSC code, which only an Indian domestic account has. Null on a "
                + "foreign account, which carries a SWIFT code instead.", nullable = true)
        String ifscCode,

        @Schema(description = "Name the account is held in, where it differs from the vendor's own "
                + "name. Null where it was not recorded.", nullable = true)
        String accountHolderName,

        @Schema(description = "SWIFT code, which only an account reachable internationally has. Null "
                + "on a domestic account.", nullable = true)
        String swift,

        @Schema(description = "Whether this is the default account.")
        @JsonProperty("default")
        boolean isDefault
) {
}
