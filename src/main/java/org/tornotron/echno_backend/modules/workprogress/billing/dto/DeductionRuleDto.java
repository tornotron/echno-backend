package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.AdjustmentEffect;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.DeductionBasis;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.DeductionKind;

@Schema(description = "A commercial adjustment the contract applies to every certified bill, with what it has taken so far.")
public record DeductionRuleDto(
        @Schema(description = "Rule id.")
        UUID id,
        @Schema(description = "Id of the contract.")
        Long subContractId,
        @Schema(description = "Type of adjustment.")
        DeductionKind kind,
        @Schema(description = "Wording shown on bills.")
        String label,
        @Schema(description = "ADD or DEDUCT.")
        AdjustmentEffect effect,
        @Schema(description = "What the rate is applied to.")
        DeductionBasis basis,
        @Schema(description = "Percentage rate, or null for a fixed amount.", nullable = true)
        BigDecimal rate,
        @Schema(description = "Flat amount per bill, in rupees, or null.", nullable = true)
        BigDecimal fixedAmount,
        @Schema(description = "Most the rule may take in total, in rupees, or null.", nullable = true)
        BigDecimal capAmount,
        @Schema(description = "Whether it applies to new certifications.")
        boolean enabled,
        @Schema(description = "Display position; lower comes first.")
        int sortOrder,
        @Schema(description = "What the rule has added or deducted on certified and approved bills so far, in rupees.")
        BigDecimal appliedToDate
) {}
