package org.tornotron.echno_backend.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.user.enums.UserRole;

import java.time.LocalDateTime;
import java.util.List;

/**
 * The fields a partial user update may carry, and the type each one is read as.
 *
 * <p>See {@code org.tornotron.echno_backend.task.dto.TaskUpdateFieldsDto} for why the endpoint
 * keeps the map at runtime and publishes this as its schema. Nothing deserializes into this class.
 *
 * <p>Its field list is kept honest by {@code PartialUpdateSchemaContractTest}, which reads the keys
 * {@code UserService.applyUpdates} actually accepts out of that method's source.
 */
@Schema(description = "Fields a partial user update may change. "
        + "Every field is optional and an absent field is left untouched. A field this schema "
        + "declares nullable is cleared by sending an explicit null; a field it does not declare "
        + "nullable refuses a null with a 400 rather than clearing. Keys not listed here are "
        + "ignored.")
public record UserUpdateFieldsDto(
        @Schema(nullable = true, description = "Full name of the user.", example = "Hrishikesh R")
        String name,

        @Schema(nullable = true, description = "Id of the organization the user lands in after signing in. Must be sent "
                + "as a number.", example = "2")
        Long defaultOrganizationId,

        @Schema(nullable = true, description = "Gender recorded for the user.", example = "MALE")
        String gender,

        @Schema(nullable = true, description = "Blood group recorded for the user.", example = "O+")
        String bloodGroup,

        @Schema(nullable = true, description = "Contact phone number of the user.", example = "+91 99400 00000")
        String phone,

        @Schema(nullable = true, description = "Date of birth, sent as an ISO date-time string.",
                example = "1998-04-12T00:00:00")
        LocalDateTime dateOfBirth,

        @Schema(nullable = true, description = "Highest qualification held.", example = "B.Tech Civil Engineering")
        String qualification,

        @Schema(nullable = true, description = "Postal address of the user.", example = "18 Anna Nagar, Chennai 600040")
        String address,

        @Schema(nullable = true, description = "Years of experience. Must be sent as a whole number.", example = "6")
        Integer experience,

        @Schema(nullable = true, description = "Stored key or URL of the uploaded CV.", example = "users/31/cv.pdf")
        String cvUrl,

        @Schema(nullable = true, description = "Emergency contact for the user.", example = "Anand, +91 88485 42511")
        String emergencyContact,

        @Schema(nullable = true, description = "Platform role held by the user.")
        UserRole role,

        @Schema(nullable = true, description = "Stored key or URL of the profile picture.",
                example = "users/31/profile.jpg")
        String profilePictureUrl,

        @Schema(nullable = true, description = "Skills recorded for the user. Replaces the existing list rather than "
                + "adding to it.", example = "[\"AutoCAD\", \"Site supervision\"]")
        List<String> skills,

        @Schema(nullable = true, description = "Certifications recorded for the user. Replaces the existing list rather "
                + "than adding to it.", example = "[\"NEBOSH IGC\"]")
        List<String> certifications
) {
}
