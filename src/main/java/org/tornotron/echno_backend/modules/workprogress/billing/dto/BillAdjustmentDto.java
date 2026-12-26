package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.AdjustmentEffect;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.AdjustmentSource;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.DeductionBasis;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.DeductionKind;

@Schema(description = "One commercial adjustment on a bill. Before certification the rule lines are a preview worked out from the contract's rules.")
public record BillAdjustmentDto(
        @Schema(description = "Null on a preview line.", nullable = true)
        UUID id,
        @Schema(description = "Contract rule it came from, or null if manual.", nullable = true)
        UUID ruleId,
        @Schema(description = "Type of adjustment.")
        DeductionKind kind,
        @Schema(description = "Wording shown on the bill.")
        String label,
        @Schema(description = "ADD or DEDUCT.")
        AdjustmentEffect effect,
        @Schema(description = "What the rule's rate is applied to.")
        DeductionBasis basis,
        @Schema(description = "Rate of the rule, or null for a flat or manual amount.", nullable = true)
        BigDecimal rate,
        @Schema(description = "Adjustment amount in rupees.")
        BigDecimal amount,
        @Schema(description = "RULE or MANUAL.")
        AdjustmentSource source,
        @Schema(description = "True for a rule line worked out on read, before certification freezes it.")
        boolean preview
) {}
