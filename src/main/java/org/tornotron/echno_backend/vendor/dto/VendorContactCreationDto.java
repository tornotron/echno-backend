package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.Getter;

@Data
@Schema(description = "Details of a new vendor contact.")
public class VendorContactCreationDto {

    @Schema(description = "Contact's name.")
    @NotBlank(message = "contact person name is required")
    private String contactPerson;

    @Schema(description = "Contact's email.")
    @NotBlank(message = "email is required")
    @Email(message = "email must be valid")
    private String email;

    @Schema(description = "Contact's phone.")
    @NotBlank(message = "phone is required")
    private String phone;

    @Schema(description = "Second phone number.")
    private String alternatePhone;

    @Getter(onMethod_ = @Schema(description = "Whether this is the primary contact."))
    private boolean isPrimary = false;
}
