package org.tornotron.echno_backend.modules.workprogress.billing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.RequirementStatus;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.RequirementType;

@Schema(description = "One thing a contract milestone needs before it can be certified for payment.")
public record MilestoneRequirementDto(
        @Schema(description = "Requirement id.")
        UUID id,
        @Schema(description = "Id of the contract.")
        Long subContractId,
        @Schema(description = "Id of the milestone.")
        Long contractMilestoneId,
        @Schema(description = "Short title.")
        String title,
        @Schema(description = "SCOPE, QUALITY_TEST, QA_QC, DOCUMENT or INSPECTION.")
        RequirementType type,
        @Schema(description = "Free-text description.", nullable = true)
        String description,
        @Schema(description = "Whether certification waits for it.")
        boolean mandatory,
        @Schema(description = "Date it is needed by, or null.", nullable = true)
        LocalDate dueDate,
        @Schema(description = "PENDING, UNDER_REVIEW, COMPLETED or NOT_APPLICABLE.")
        RequirementStatus status,
        @Schema(description = "Free-text remarks.", nullable = true)
        String remarks,
        @Schema(description = "Display position; lower comes first.")
        int sortOrder
) {}
