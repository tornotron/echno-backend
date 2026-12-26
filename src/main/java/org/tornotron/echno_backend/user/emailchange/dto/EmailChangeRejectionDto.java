package org.tornotron.echno_backend.user.emailchange.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Why a System Admin refused an email change. The person is told this reason.")
public record EmailChangeRejectionDto(
        @Schema(description = "Reason shown to the person.", nullable = true, example = "Please use your company address.")
        @Size(max = 500)
        String reason) {
}
