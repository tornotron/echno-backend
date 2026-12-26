package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What comparing a revised BOQ with the file it replaces proposed: one change per changed field, "
        + "plus items added and removed, each a CHANGE candidate to review.")
public record RevisionDiffDto(@Schema(description = "Items compared.") int itemsCompared, @Schema(description = "Field changes proposed.") int changesProposed, @Schema(description = "Items new in the revision.") int itemsAdded, @Schema(description = "Items missing from the revision.") int itemsRemoved) {
}
