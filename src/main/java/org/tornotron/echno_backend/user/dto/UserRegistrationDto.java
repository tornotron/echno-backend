package org.tornotron.echno_backend.user.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.LocalDateTime;

@Schema(description = "Details for registering a user.")
public record UserRegistrationDto(
        @Schema(description = "Sign-in user name.")
        @NotBlank(message = "userName is required")
        @Size(min = 3, max = 50, message = "userName must be between 3 and 50 characters")
        @Pattern(regexp = "\\S+",message = "userName cannot contain any space")
        String userName,

        @Schema(description = "Display name.")
        @NotBlank(message = "name is required")
        String name,

        @Schema(description = "Phone number.")
        @NotBlank(message = "phone is required")
        String phone,

        @Schema(description = "Gender.")
        @NotBlank(message = "gender is required")
        String gender,

        @Schema(description = "Date of birth.")
        @NotNull(message = "dateOfBirth is required")
        @JsonFormat(shape = JsonFormat.Shape.STRING, lenient = OptBoolean.FALSE)
        LocalDateTime dateOfBirth,

        @Schema(description = "Optional. The legacy role stored on the user; OWNER when absent.",
                allowableValues = {"OWNER", "CO_FOUNDER", "HR_MANAGER", "EMPLOYEE", "STUDENT", "MANAGEMENT",
                        "ADMINISTRATOR"},
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        String role,

        // Checked here as well as in the form, so a direct call cannot register a user who has not
        // accepted the terms. A missing value is refused with its own message rather than passing,
        // which is what @AssertTrue alone would do with a null.
        @Schema(description = "Must be true: the user accepts the terms.")
        @NotNull(message = "acceptTerms is required")
        @AssertTrue(message = "acceptTerms must be true")
        Boolean acceptTerms,

        @Schema(description = "Sign-in email.")
        @NotBlank(message = "email is required")
        @Email
        @Size(max = 100, message = "email must be at most 100 characters")
        String email,

        @Schema(description = "Initial password.")
        @NotBlank(message = "password is required")
        String password,

        @Schema(description = "Organisation opened at sign-in, or null.")
        Long defaultOrganizationId
) {
}
