package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * The body of a client-remarks setting update. A single explicit boolean, so a retried request cannot
 * flip the setting twice.
 *
 * @param blockChanges The value to store.
 */
@Schema(description = "Sets whether an open client remark holds its item")
public record ClientRemarksSettingUpdateDto(
        @NotNull @Schema(description = "True to hold an item while it has an open client remark, false to only "
                + "record and route remarks", example = "true")
        Boolean blockChanges) {
}
