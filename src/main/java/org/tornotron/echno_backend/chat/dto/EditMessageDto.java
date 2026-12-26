package org.tornotron.echno_backend.chat.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Payload to edit the body of an existing message.")
public record EditMessageDto(
        @Schema(description = "New message body.", example = "Concrete pour on block C is done, cured overnight.")
        @NotBlank
        String content
) {
}
