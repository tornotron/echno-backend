package org.tornotron.echno_backend.goodsReceivedNote.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;

@Schema(description = "Payload to update the editable header fields of an existing goods received note. "
        + "Line items are not changed through this payload.")
public record GoodsReceivedNoteUpdateDto(
        @Schema(description = "Id of the GRN to update.", example = "231")
        @NotNull(message = "GRN ID is required")
        Long id,

        @Schema(description = "Revised receipt date.", example = "2026-08-01T10:30:00")
        LocalDateTime receivedOn,

        @Schema(description = "Revised receiving employee.", example = "15")
        Long receivedByEmployeeId,

        @Schema(description = "Revised delivery challan number.", example = "DC-88213")
        String deliveryChallanNumber,

        @Schema(description = "Revised vendor invoice number.", example = "INV-5567")
        String invoiceNumber,

        @Schema(description = "Revised vendor invoice amount.", example = "41475.00")
        Double invoiceAmount,

        @Schema(description = "Revised storage location.", example = "7")
        Long storageLocationId
) {
}
