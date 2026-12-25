package org.tornotron.echno_backend.user.emailchange.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A request to change the address the caller signs in with.")
public record EmailChangeRequestCreationDto(
        @Schema(description = "The address to sign in with from now on.", example = "asha.new@example.com")
        @NotBlank @Email @Size(max = 320)
        String newEmail) {
}
