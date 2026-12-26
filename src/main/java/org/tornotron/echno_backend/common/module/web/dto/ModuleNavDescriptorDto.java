package org.tornotron.echno_backend.common.module.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** One navigation intent of a module, as published to the web loader. */
@Schema(description = "A navigation entry a module adds to the clients.")
public record ModuleNavDescriptorDto(
        @Schema(description = "Menu text.")
        String label,
        @Schema(description = "Menu section.")
        String section,
        @Schema(description = "Client route.")
        String path,
        @Schema(description = "Icon name.", nullable = true) String icon,
        @Schema(description = "Permissions needed to see it.")
        List<String> requiredPermissions) {
}
