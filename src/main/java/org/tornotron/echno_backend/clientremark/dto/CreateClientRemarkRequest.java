package org.tornotron.echno_backend.clientremark.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;

/** A client's remark on an item they can see. 2000 characters is the width of the body column. */
@Schema(description = "Payload to leave a client remark on a task, inspection or bill.")
public record CreateClientRemarkRequest(
        @Schema(description = "The kind of item the remark is about.", example = "INSPECTION")
        @NotNull ClientRemarkItemType itemType,

        @Schema(description = "Id of the item: a number for a task, a UUID for an inspection or a bill.",
                example = "7c9e6679-7425-40de-944b-e07fc1f90ae7")
        @NotBlank @Size(max = 64) String itemId,

        @Schema(description = "What the client wants the responsible person to address. Required.",
                example = "The waterproofing on the east terrace looks incomplete in the photos.")
        @NotBlank @Size(max = 2000) String body
) {}
