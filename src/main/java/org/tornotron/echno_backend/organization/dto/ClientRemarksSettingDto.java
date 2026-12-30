package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The organization's client-remarks setting as the admin screen reads and writes it.
 *
 * @param organizationId The organization the setting belongs to.
 * @param blockChanges   Whether an open client remark holds its item against staff changes.
 */
@Schema(description = "Whether an open client remark holds its item in this organization")
public record ClientRemarksSettingDto(
        @Schema(description = "The organization the setting belongs to", example = "1") Long organizationId,
        @Schema(description = "True when staff cannot change or add to an item while it has an open client "
                + "remark. On by default.", example = "true") boolean blockChanges) {
}
