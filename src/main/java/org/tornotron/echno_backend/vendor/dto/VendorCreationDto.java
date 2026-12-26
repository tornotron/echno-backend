package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "Details of a new vendor.")
public record VendorCreationDto(
        @Schema(description = "Vendor name.")
        @NotBlank(message = "vendor name is required")
        @Size(min = 1, max = 100, message = "vendor name must be between 1 and 100 characters")
        String vendorName,

        @Schema(description = "Street address.")
        @Size(max = 200, message = "vendor address must not exceed 200 characters")
        String vendorAddress,

        @Schema(description = "Vendor email.")
        @NotBlank(message = "vendor email is required")
        @Email(message = "vendor email must be valid")
        String vendorEmail,

        @Schema(description = "City.")
        String city,

        @Schema(description = "State.")
        String state,

        @Schema(description = "Postal PIN code.")
        String pinCode,

        @Schema(description = "Country.")
        String country,

        @Schema(description = "Website address.")
        String website,

        @Schema(description = "MATERIALS, EQUIPMENTS, SERVICES, TRANSPORT or OTHERS.")
        @NotBlank(message = "type is required")
        String type,

        @Schema(description = "ACTIVE, INACTIVE, SUSPENDED or BLACKLISTED.")
        @NotBlank(message = "status is required")
        String status,

        @Schema(description = "Free-text notes.")
        String notes,

        @Schema(description = "Id of the owning organisation.")
        Long organizationId,

        @Schema(description = "Contact people.")
        @Valid
        List<VendorContactCreationDto> contacts,

        @Schema(description = "Tax registrations.")
        @Valid
        List<VendorTaxIdentifierCreationDto> taxIdentifiers,

        @Schema(description = "Bank accounts of the vendor.")
        @Valid
        List<VendorBankAccountCreationDto> bankAccounts,

        @Schema(description = "Credit terms agreed with the vendor.")
        @Valid
        VendorPaymentTermsCreationDto paymentTerms
) {
}
