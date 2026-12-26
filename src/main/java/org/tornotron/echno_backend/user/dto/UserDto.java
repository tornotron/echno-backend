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
    private Long id;
    private String name;
    private String gender;
    private String address;
    private String bloodGroup;
    private String email;
    private String phone;
    private LocalDateTime dateOfBirth;
    private String qualification;
    private List<String> skills;
    private List<String> certifications;
    private Integer experience;
    private String cvUrl;
    private String emergencyContact;
    private UserRole role;
    private String profilePictureUrl;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Long defaultOrganizationId;
    private List<AttachmentDto> attachments;
}
