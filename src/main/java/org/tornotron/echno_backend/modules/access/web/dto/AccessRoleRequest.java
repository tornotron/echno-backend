package org.tornotron.echno_backend.modules.access.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * What a role is called and what it says about itself. Its grants and grantable roles are set
 * separately.
 *
 * @param name        what the screen shows, unique in the organization ignoring case; a new
 *                    role's slug is made from it
 * @param subtitle    a short qualifier under the name, or null
 * @param description what the role is for, or null
 */
@Schema(description = "Name and details of an access role.")
public record AccessRoleRequest(
        @Schema(description = "Role name, unique in the organisation ignoring case.")
        @NotBlank @Size(max = 120) String name,
        @Schema(description = "Short qualifier under the name, or null.")
        @Size(max = 120) String subtitle,
        @Schema(description = "What the role is for, or null.")
        @Size(max = 2000) String description) {
}
