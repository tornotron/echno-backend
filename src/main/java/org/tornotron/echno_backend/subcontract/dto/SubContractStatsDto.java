package org.tornotron.echno_backend.subcontract.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Subcontract counts and money figures over the same records as the subcontract listing (#1130).
 */
@Schema(description = "Counts and value of subcontracts.")
public record SubContractStatsDto(
        @Schema(description = "Every subcontract in the organization that matches the filters.")
        long total,
        @Schema(description = "Count per status, keyed by the status wire value. Every status is present, zero when "
                + "none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Count per contract type, keyed by the type wire value. Every type is present, zero "
                + "when none match.")
        Map<String, Long> byType,
        @Schema(description = "Status active.")
        long active,
        @Schema(description = "Sum of the contract values of the subcontracts in force or done: active, on hold, "
                + "completed or expired. Drafts and terminated contracts are excluded.")
        BigDecimal committedValue,
        @Schema(description = "Sum of the amounts paid, over every matching subcontract.")
        BigDecimal totalPaid,
        @Schema(description = "Sum of the amounts still due, over every matching subcontract.")
        BigDecimal totalDue) {
}
