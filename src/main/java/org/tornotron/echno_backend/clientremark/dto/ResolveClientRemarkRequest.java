package org.tornotron.echno_backend.clientremark.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** How a remark was addressed. Required; 2000 characters is the width of the note column. */
@Schema(description = "Payload to resolve a client remark, carrying the note that says how it was addressed.")
public record ResolveClientRemarkRequest(
        @Schema(description = "How the remark was addressed. Required.",
                example = "Second coat applied on 2 Jan; photos added to the inspection.")
        @NotBlank @Size(max = 2000) String note
) {}
