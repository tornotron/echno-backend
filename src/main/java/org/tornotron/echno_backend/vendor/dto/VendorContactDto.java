package org.tornotron.echno_backend.vendor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.Getter;

/**
 * A contact person at a vendor, as it is served. A field without {@code nullable = true} is one
 * the schema behind it makes {@code NOT NULL}; see {@code ReviewedResponseSchemas}.
 */
@Data
@Schema(description = "A contact person of a vendor.")
public class VendorContactDto {

    @Schema(description = "Contact id.")
    private Long id;

    @Schema(description = "Contact's name.")
    private String contactPerson;

    @Schema(description = "Contact's email.")
    private String email;

    @Schema(description = "Contact's phone.")
    private String phone;

    @Schema(description = "Second number for this contact. Null where only one was given.",
            nullable = true)
    private String alternatePhone;

    @Getter(onMethod_ = @Schema(description = "Whether this is the primary contact."))
    private boolean isPrimary;
}
