package org.tornotron.echno_backend.finance.ledger.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "A postal address, used for customer billing.")
public record AddressDto(
        @Schema(description = "First address line. Null where the customer's address does not carry it.",
                example = "12 Marina Boulevard", nullable = true)
        @Size(max = 200,message = "Address line 1 cannot exceed 200 characters")
        String line1,

        @Schema(description = "Second address line. Null where the customer's address does not carry it.",
                example = "Suite 400", nullable = true)
        @Size(max = 200,message = "Address line 2 cannot exceed 200 characters")
        String line2,

        @Schema(description = "City. Null where the customer's address does not carry it.",
                example = "Chennai", nullable = true)
        @Size(max = 100,message = "City cannot exceed 100 characters")
        String city,

        @Schema(description = "State or province. Null where the customer's address does not carry it.",
                example = "Tamil Nadu", nullable = true)
        @Size(max = 100,message = "State cannot exceed 100 characters")
        String state,

        @Schema(description = "GST state code. Null where the customer's address does not carry it.",
                example = "33", nullable = true)
        @Size(max = 2,message = "State code cannot exceed 2 characters")
        String stateCode,

        @Schema(description = "Postal or PIN code. Null where the customer's address does not carry it.",
                example = "600001", nullable = true)
        @Size(max = 20,message = "Postal code cannot exceed 20 characters")
        String postalCode,

        @Schema(description = "ISO 3166-1 alpha-2 country code. Null where the customer's address does not carry "
                + "it.", example = "IN", nullable = true)
        @Size(max = 2,message = "Country code cannot exceed 2 characters")
        String country
) {
}
