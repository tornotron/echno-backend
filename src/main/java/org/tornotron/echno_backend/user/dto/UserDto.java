package org.tornotron.echno_backend.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.user.enums.UserRole;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A user account.")
public record UserDto(
        @Schema(description = "User id.")
        Long id,

        @Schema(description = "Display name.")
        String name,

        @Schema(description = "Gender.")
        String gender,

        @Schema(description = "Postal address.")
        String address,

        @Schema(description = "Blood group.")
        String bloodGroup,

        @Schema(description = "Sign-in email.")
        String email,

        @Schema(description = "Phone number.")
        String phone,

        @Schema(description = "Date of birth.")
        LocalDateTime dateOfBirth,

        @Schema(description = "Qualification.")
        String qualification,

        @Schema(description = "Skills listed.")
        List<String> skills,

        @Schema(description = "Certifications held.")
        List<String> certifications,

        @Schema(description = "Work experience in years.")
        Integer experience,

        @Schema(description = "Link to the CV.")
        String cvUrl,

        @Schema(description = "Emergency contact.")
        String emergencyContact,

        @Schema(description = "Platform-level user role.")
        UserRole role,

        @Schema(description = "Link to the profile picture.")
        String profilePictureUrl,

        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,

        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt,

        @Schema(description = "Organisation opened at sign-in, or null.")
        Long defaultOrganizationId,

        @Schema(description = "Attached files.")
        List<AttachmentDto> attachments
) {
}
