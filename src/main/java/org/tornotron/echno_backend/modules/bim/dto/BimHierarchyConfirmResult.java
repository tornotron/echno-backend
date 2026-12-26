package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDateTime;

@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "What confirming a proposed site structure created or matched.")
public record BimHierarchyConfirmResult(
        LocalDateTime confirmedAt,
        int nodesCreated,
        int nodesMatched,
        int elementsLinked,
        int elementsSkipped
) {}
