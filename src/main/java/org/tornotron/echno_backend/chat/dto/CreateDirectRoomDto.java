package org.tornotron.echno_backend.chat.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Payload to open (or reuse) a one-to-one direct room with another employee.")
public record CreateDirectRoomDto(
        @Schema(description = "Employee id of the other party in the direct conversation.", example = "9")
        @NotNull
        Long employeeId
) {
}
