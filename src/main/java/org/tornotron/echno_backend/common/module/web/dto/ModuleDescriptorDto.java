package org.tornotron.echno_backend.common.module.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * A module as the web app sees it. Consumed by {@code echno-core} and {@code echno-web}; the
 * field names are the contract, so rename them only together with both clients.
 *
 * <p>{@code enabled} is the installed-level state (the module is compiled in and its kill switch
 * is on). {@code entitled} is whether the caller's organization holds the module's feature. A
 * module is usable by the organization only when both are true and its dependencies are usable
 * too, which is exactly the set the {@code /enabled} route returns.
 */
@Schema(description = "A module, whether it is switched on and whether the organization holds it.")
public record ModuleDescriptorDto(
        @Schema(description = "Module id.")
        String id,
        @Schema(description = "Display name.")
        String name,
        @Schema(description = "Module version.")
        String version,
        @Schema(description = "Subscription feature that grants it, or null.", nullable = true) String entitlementFeatureKey,
        @Schema(description = "Whether the module is switched on.")
        boolean enabled,
        @Schema(description = "Whether the organisation holds it.")
        boolean entitled,
        @Schema(description = "Navigation entries.")
        List<ModuleNavDescriptorDto> nav,
        @Schema(description = "Permissions the module defines.")
        List<String> permissions) {
}
