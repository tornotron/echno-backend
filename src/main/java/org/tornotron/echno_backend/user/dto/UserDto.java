package org.tornotron.echno_backend.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.user.enums.UserRole;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "A user account.")
public class UserDto {
    @Schema(description = "User id.")
    private Long id;
    @Schema(description = "Display name.")
    private String name;
    @Schema(description = "Gender.")
    private String gender;
    @Schema(description = "Postal address.")
    private String address;
    @Schema(description = "Blood group.")
    private String bloodGroup;
    @Schema(description = "Sign-in email.")
    private String email;
    @Schema(description = "Phone number.")
    private String phone;
    @Schema(description = "Date of birth.")
    private LocalDateTime dateOfBirth;
    @Schema(description = "Qualification.")
    private String qualification;
    @Schema(description = "Skills listed.")
    private List<String> skills;
    @Schema(description = "Certifications held.")
    private List<String> certifications;
    @Schema(description = "Work experience in years.")
    private Integer experience;
    @Schema(description = "Link to the CV.")
    private String cvUrl;
    @Schema(description = "Emergency contact.")
    private String emergencyContact;
    @Schema(description = "Platform-level user role.")
    private UserRole role;
    @Schema(description = "Link to the profile picture.")
    private String profilePictureUrl;
    @Schema(description = "UTC time the record was created.")
    private LocalDateTime createdAt;
    @Schema(description = "UTC time of the last change.")
    private LocalDateTime updatedAt;
    @Schema(description = "Organisation opened at sign-in, or null.")
    private Long defaultOrganizationId;
    @Schema(description = "Attached files.")
    private List<AttachmentDto> attachments;
}
