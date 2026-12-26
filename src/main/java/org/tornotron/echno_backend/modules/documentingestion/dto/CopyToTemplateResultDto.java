package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** What a copy into checklist templates did: each template changed, and the outcome of each row asked for. */
@Schema(description = "The checklist templates the rows were copied into, and the outcome of each row.")
public record CopyToTemplateResultDto(@Schema(description = "Templates that gained check points.") List<TemplateCopy> templates, @Schema(description = "Outcome per requested row.") List<RowOutcome> rows) {

    /** How a row fared. */
    public enum Outcome {
        COPIED, ALREADY_COPIED, NO_TRADE, NOT_FOUND
    }

    /**
     * One template the call changed.
     *
     * @param created Whether the call defined the template, the trade having none
     * @param active Whether new inspections are created from it; an inactive template keeps the items unused
     */
    @Schema(description = "A checklist template the call added check points to.")
    public record TemplateCopy(@Schema(description = "Id of the template.") UUID templateId, @Schema(description = "Trade id.") UUID tradeId, @Schema(description = "Trade name.") String tradeName, @Schema(description = "Template name.") String templateName, @Schema(description = "Template version.") int version,
                               @Schema(description = "True if the call created the template.")
                               boolean created, @Schema(description = "Whether the template is active.") boolean active, @Schema(description = "Check points added.") int itemsAdded) {
    }

    @Schema(description = "The outcome of one row asked for.")
    public record RowOutcome(@Schema(description = "Quality requirement asked for.") UUID requirementId, @Schema(description = "What happened to the row.") Outcome outcome,
                             @Schema(description = "Template it went to, or null.", nullable = true) UUID templateId,
                             @Schema(description = "Check point created, or null.", nullable = true) UUID templateItemId,
                             @Schema(description = "Explanation, or null.", nullable = true) String message) {
    }
}
