package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.CheckItemStatus;

/**
 * Records one check point on its own (#1155), so two inspectors working through different
 * check points of the same inspection do not overwrite each other. Every field is optional and
 * a null leaves the stored value as it is; send an empty string to clear the remarks or the
 * measurement.
 */
@Schema(description = "Result of a single check point. Fields left null keep their stored value.")
public record RecordCheckItemRequest(
        @Schema(description = "Result of the check. not-done needs a remark, either in this request "
                + "or already stored.", example = "passed", nullable = true)
        CheckItemStatus status,
        @Schema(description = "Remarks recorded against the check point. An empty string clears them.",
                example = "Within tolerance", nullable = true)
        @Size(max = 1000) String remarks,
        @Schema(description = "Measured value recorded on site. An empty string clears it. The "
                + "deviation is recomputed from it and the expected value.", example = "148mm",
                nullable = true)
        @Size(max = 200) String measurement,
        @Schema(description = "Optional. The inspection's version as the client last read it. When "
                + "sent and no longer current the save is refused with 409. Leave it out to record "
                + "this check point whatever has happened to the others, which is the point of "
                + "saving one at a time.", nullable = true, example = "3")
        Long version
) {}
