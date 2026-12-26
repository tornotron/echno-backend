package org.tornotron.echno_backend.modules.inspections.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

@Schema(description = "What happened to each item, in the order posted.")
public record IntakeBatchResponse(
        @Schema(description = "Number of observations created.")
        int created,
        @Schema(description = "Number already present under their externalRef.")
        int existing,
        @Schema(description = "Number of items refused.")
        int rejected,
        @Schema(description = "One entry per posted item.")
        List<Item> results
) {

    public enum Status { CREATED, EXISTING, REJECTED }

    @Schema(description = "One item's outcome.")
    public record Item(
            @Schema(description = "Position in the posted list, from 0.")
            int index,
            @Schema(description = "Producer's id of the item.", nullable = true) String externalRef,
            @Schema(description = "CREATED, EXISTING or REJECTED.")
            Status status,
            @Schema(description = "Set unless the item was rejected.", nullable = true) UUID observationId,
            @Schema(description = "Set when the item was rejected.", nullable = true) Error error
    ) {}

    @Schema(description = "Why an item was refused.")
    public record Error(
            @Schema(description = "VALIDATION, PROJECT_NOT_FOUND, INSPECTION_NOT_FOUND, ATTACHMENT_NOT_FOUND, ATTACHMENT_NOT_ALLOWED, "
                    + "INVALID_GEOMETRY, UNKNOWN_MODEL_VERSION, MODEL_NOT_ACTIVE, UNKNOWN_CLASS, SHAPE_MISMATCH, "
                    + "DUPLICATE_IN_BATCH or INTERNAL.")
            String code,
            @Schema(description = "Field at fault, or null.", nullable = true) String field,
            @Schema(description = "What was wrong.")
            String message
    ) {}
}
