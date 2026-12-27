package org.tornotron.echno_backend.enquiry;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A submission of the public contact or demo form. */
@Schema(description = "A submission of the website's contact or demo form")
public record EnquiryRequest(
        @Schema(description = "Which form this is")
        @NotNull EnquiryType type,

        @Schema(description = "The visitor's name")
        @NotBlank @Size(max = 100) String name,

        @Schema(description = "Where to reply; becomes the Reply-To of the email")
        @NotBlank @Size(max = 254) @Email @Pattern(regexp = "[^\\s@<>,;]+@[^\\s@<>,;]+\\.[^\\s@<>,;]+",
                message = "must be an email address") String email,

        @Schema(description = "Company name; required for a demo request")
        @Size(max = 200) String company,

        @Schema(description = "Contact form: the chosen subject")
        @Size(max = 100) String subject,

        @Schema(description = "Demo form: the chosen team size")
        @Size(max = 20) String teamSize,

        @Schema(description = "Contact form: the message; required there")
        @Size(max = 5000) String message,

        @Schema(description = "Honeypot: a field no person sees. A submission that fills it is "
                + "answered as accepted and discarded")
        @Size(max = 500) String website) {

    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "a contact enquiry needs a message")
    public boolean isMessagePresent() {
        return type != EnquiryType.CONTACT || (message != null && !message.isBlank());
    }

    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "a demo request needs a company")
    public boolean isCompanyPresent() {
        return type != EnquiryType.DEMO || (company != null && !company.isBlank());
    }
}
