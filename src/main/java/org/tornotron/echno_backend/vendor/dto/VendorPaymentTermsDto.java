package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/**
 * The payment terms agreed with a vendor, as they are served. A field without
 * {@code nullable = true} is one the schema behind it makes {@code NOT NULL}; see
 * {@code ReviewedResponseSchemas}.
 */
@Schema(description = "Payment terms agreed with a vendor.")
public record VendorPaymentTermsDto(
        @Schema(description = "Payment terms id.")
        Long id,

        @Schema(description = "Credit period code, for example NET30.")
        String paymentTerms,

        @Schema(description = "Ceiling on what may be outstanding with this vendor. Null where no "
                + "limit was agreed, which is not the same as a limit of zero.", nullable = true)
        BigDecimal creditLimit,

        @Schema(description = "Days allowed before payment falls due. Null where no period was "
                + "agreed, leaving the due date to whatever the invoice states.", nullable = true)
        Integer creditDays
) {
}
