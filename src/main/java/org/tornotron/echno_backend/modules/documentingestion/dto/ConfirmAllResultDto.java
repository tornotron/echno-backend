package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What \"confirm all\" confirmed, and the readers it queued.")
public record ConfirmAllResultDto(@Schema(description = "Documents confirmed.") int documentsConfirmed, @Schema(description = "Segments confirmed.") int segmentsConfirmed, @Schema(description = "Reader jobs queued.") int jobsQueued,
                                  @Schema(description = "Documents still to confirm, beyond this call's page; call again while above zero")
                                  int remaining) {
}
