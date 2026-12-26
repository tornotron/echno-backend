package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.Getter;

/**
 * A vendor bank account, as it is served. A field without {@code nullable = true} is one the
 * schema behind it makes {@code NOT NULL}; see {@code ReviewedResponseSchemas}.
 */
@Data
@Schema(description = "A vendor's bank account.")
public class VendorBankAccountDto {

    @Schema(description = "Bank account id.")
    private Long id;

    @Schema(description = "Bank name.")
    private String bankName;

    @Schema(description = "Bank account number.")
    private String accountNumber;

    @Schema(description = "IFSC code, which only an Indian domestic account has. Null on a "
            + "foreign account, which carries a SWIFT code instead.", nullable = true)
    private String ifscCode;

    @Schema(description = "Name the account is held in, where it differs from the vendor's own "
            + "name. Null where it was not recorded.", nullable = true)
    private String accountHolderName;

    @Schema(description = "SWIFT code, which only an account reachable internationally has. Null "
            + "on a domestic account.", nullable = true)
    private String swift;

    @Getter(onMethod_ = @Schema(description = "Whether this is the default account."))
    private boolean isDefault;
}
