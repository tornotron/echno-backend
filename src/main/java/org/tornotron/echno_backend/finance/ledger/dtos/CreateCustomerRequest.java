package org.tornotron.echno_backend.finance.ledger.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

@Schema(description = "Payload to create a customer. The customer code must be unique within the tenant.")
public record CreateCustomerRequest(
            @Schema(description = "Customer code, unique within the tenant.", example = "CUST-0042")
            @NotBlank @Size(max = 30)
        String code,

            @Schema(description = "Customer name.", example = "Riverside Builders Pvt Ltd")
            @NotBlank @Size(max = 200)
        String name,

            @Schema(description = "GST identification number.", example = "29ABCDE1234F1Z5")
            @Size(max = 15)
        String gstin,

            @Schema(description = "Permanent account number.", example = "ABCDE1234F")
            @Size(max = 10)
        String pan,

            @Schema(description = "Contact email address.", example = "accounts@assethomes.example")
            @Email @Size(max = 200)
        String email,

            @Schema(description = "Contact phone number.", example = "+91 98765 43210")
            @Size(max = 20)
        String phone,

            @Schema(description = "Billing address.")
            @Valid
        AddressDto billingAddress,

            @Schema(description = "Credit limit extended to the customer.", example = "500000.00")
            @DecimalMin("0.0")
        BigDecimal creditLimit,

            @Schema(description = "Default payment terms in days, between 0 and 365.", example = "30")
            @Min(0)
            @Max(365)
        Integer paymentTermsDays
) {
}
