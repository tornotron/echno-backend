package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.CheckItemStatus;

import java.util.List;
import java.util.UUID;

/**
 * Check-point payload shared by the create and update requests. The inspection's
 * passed, failed and total counts are derived server-side from the supplied
 * check items; the client does not set them, and neither is the deviation, which
 * the server computes from the measurement and the expected value.
 */
@Schema(description = "A single checklist item within an inspection.")
public record InspectionCheckItemRequest(
        @Schema(description = "Grouping the check point belongs to.", example = "Reinforcement")
        @NotBlank @Size(max = 200) String category,
        @Schema(description = "What is being checked.", example = "Rebar spacing matches drawing")
        @NotBlank @Size(max = 500) String checkPoint,
        @Schema(description = "Reference specification or tolerance for the check point.", example = "150mm c/c +/- 10mm")
        @Size(max = 1000) String specification,
        @Schema(description = "Result of the check. pending is the unanswered state and blocks submission; "
                + "not-done records that the check could not be carried out and needs a remark.",
                example = "passed")
        @NotNull CheckItemStatus status,
        @Schema(description = "Free-text remarks recorded against the check point. Mandatory when the "
                + "status is not-done.", example = "Minor deviation at grid line C4, within tolerance")
        @Size(max = 1000) String remarks,
        @Schema(description = "Whether supporting photos are required for this check point. A passed or "
                + "failed check point with this set needs at least one photo before the inspection can "
                + "be submitted.", example = "true")
        boolean photosRequired,
        @Schema(description = "URLs or references of photos attached to this check point.")
        List<@Size(max = 500) String> photos,
        @Schema(description = "Measured value recorded on site.", example = "148mm")
        @Size(max = 200) String measurement,
        @Schema(description = "Value expected per specification.", example = "150mm")
        @Size(max = 200) String expectedValue,
        @Schema(description = "What makes this check point pass, copied from the checklist template.",
                example = "Spacing measured at three locations per bay")
        @Size(max = 1000) String acceptanceCriterion,
        @Schema(description = "Permitted band around the expected value.", example = "+/- 10 mm")
        @Size(max = 100) String tolerance,
        @Schema(description = "IFC GlobalId of the BIM element this check point covers, when the "
                + "inspection was carried out against a model.", example = "1kTvXnbbzCWw8lcMd1dR4o")
        @Size(max = 100) String bimElementGuid,
        @Schema(description = "Priority of this check point.", example = "high")
        @Size(max = 20) String priority,
        @Schema(description = "Site structure node the check point covers, a zone or element of the inspection's project. Null keeps the check point unplaced.", nullable = true)
        UUID spatialNodeId
) {}
