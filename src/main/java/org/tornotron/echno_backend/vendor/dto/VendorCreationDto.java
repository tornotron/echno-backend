package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "Details of a new vendor.")
public class VendorCreationDto {

    @Schema(description = "Vendor name.")
    @NotBlank(message = "vendor name is required")
    @Size(min = 1, max = 100, message = "vendor name must be between 1 and 100 characters")
    private String vendorName;

    @Schema(description = "Street address.")
    @Size(max = 200, message = "vendor address must not exceed 200 characters")
    private String vendorAddress;

    @Schema(description = "Vendor email.")
    @NotBlank(message = "vendor email is required")
    @Email(message = "vendor email must be valid")
    private String vendorEmail;

    @Schema(description = "City.")
    private String city;

    @Schema(description = "State.")
    private String state;

    @Schema(description = "Postal PIN code.")
    private String pinCode;

    @Schema(description = "Country.")
    private String country;

    @Schema(description = "Website address.")
    private String website;

    @Schema(description = "MATERIALS, EQUIPMENTS, SERVICES, TRANSPORT or OTHERS.")
    @NotBlank(message = "type is required")
    private String type;

    @Schema(description = "ACTIVE, INACTIVE, SUSPENDED or BLACKLISTED.")
    @NotBlank(message = "status is required")
    private String status;

    @Schema(description = "Free-text notes.")
    private String notes;

    @Schema(description = "Id of the owning organisation.")
    private Long organizationId;

    @Schema(description = "Contact people.")
    @Valid
    private List<VendorContactCreationDto> contacts;

    @Schema(description = "Tax registrations.")
    @Valid
    private List<VendorTaxIdentifierCreationDto> taxIdentifiers;

    @Schema(description = "Bank accounts of the vendor.")
    @Valid
    private List<VendorBankAccountCreationDto> bankAccounts;

    @Schema(description = "Credit terms agreed with the vendor.")
    @Valid
    private VendorPaymentTermsCreationDto paymentTerms;
}
