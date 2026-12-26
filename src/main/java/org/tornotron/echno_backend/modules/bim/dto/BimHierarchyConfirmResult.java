package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDateTime;

@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "What confirming a proposed site structure created or matched.")
public record BimHierarchyConfirmResult(
        @Schema(description = "UTC time of confirmation.")
        LocalDateTime confirmedAt,
        @Schema(description = "Site nodes created.")
        int nodesCreated,
        @Schema(description = "Existing site nodes matched.")
        int nodesMatched,
        @Schema(description = "Elements linked to site nodes.")
        int elementsLinked,
        @Schema(description = "Elements left unlinked.")
        int elementsSkipped
) {}
