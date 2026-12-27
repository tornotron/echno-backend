package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.vendor.enums.TaxIdentifierType;

/**
 * A tax registration held by a vendor, as it is served. Every column behind this schema is
 * {@code NOT NULL}, so no field here admits null; see {@code ReviewedResponseSchemas}.
 */
@Schema(description = "A vendor's tax registration.")
public record VendorTaxIdentifierDto(
        @Schema(description = "Tax registration id.")
        Long id,

        @Schema(description = "GST, PAN, VAT, TAX_ID, TAN, TIN, CIN or OTHER.")
        TaxIdentifierType type,

        @Schema(description = "Registration number.")
        String value
) {
}
