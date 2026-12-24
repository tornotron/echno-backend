package org.tornotron.echno_backend.common.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Whether a file is shared with the client or owner of its project.
 *
 * @param sharedWithClient true to let the client or owner read the file, false to stop
 */
@Schema(description = "Whether a file is shared with the client or owner of its project.")
public record AttachmentSharingDto(
        @Schema(description = "True to let the client or owner read the file, false to stop.", example = "true",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull Boolean sharedWithClient) {
}
