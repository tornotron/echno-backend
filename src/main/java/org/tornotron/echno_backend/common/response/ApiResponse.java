package org.tornotron.echno_backend.common.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
@Schema(description = "A plain message reporting what was done.")
public class ApiResponse {
    @Schema(description = "Human-readable result.")
    private String message;
}
