package org.tornotron.echno_backend.goodsReceivedNote.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * A goods received note as it is served. A field without {@code nullable = true} is one the
 * schema, the mapper or the entity behind it establishes as always present; see
 * {@code ReviewedResponseSchemas} for which is which.
 */
@Schema(description = "A goods received note with its vendor, project, storage location and received line items.")
public record GoodsReceivedNoteDto(
        @Schema(description = "Unique GRN id.", example = "231")
        Long id,

        @Schema(description = "Goods received note number.", example = "GRN-2026-0042")
        String grnNumber,

        @Schema(description = "When the goods were received.", example = "2026-08-01T10:30:00")
        LocalDateTime receivedOn,

        @Schema(description = "Employee who received the goods. Null where the receipt was not "
                + "attributed to one.", nullable = true)
        EmployeeDto receivedBy,

        @Schema(description = "Vendor the goods were received from. Null on a receipt booked without "
                + "one, for example an internal transfer.", example = "17", nullable = true)
        Long vendorId,

        @Schema(description = "Vendor name. Null whenever vendorId is.",
                example = "Ambuja Cements Ltd", nullable = true)
        String vendorName,

        @Schema(description = "Purchase order the receipt is matched against. Null on a receipt "
                + "booked without one.", example = "108", nullable = true)
        Long purchaseOrderId,

        @Schema(description = "Purchase order number. Null whenever purchaseOrderId is.",
                example = "PO-2026-0311", nullable = true)
        String purchaseOrderNumber,

        @Schema(description = "Vendor delivery challan number. Null where none was recorded.",
                example = "DC-88213", nullable = true)
        String deliveryChallanNumber,

        @Schema(description = "Vendor invoice number for the receipt. Null where none was supplied.",
                example = "INV-5567", nullable = true)
        String invoiceNumber,

        @Schema(description = "Vendor invoice amount for the receipt. Null where no invoice was "
                + "supplied, which is not the same as an invoice for zero.", example = "41475.00",
                nullable = true)
        Double invoiceAmount,

        @Schema(description = "Project the goods were received for. The column permits null. Every "
                + "route the application offers requires a project, so a null here names a row that "
                + "did not come through one, such as a database migrated from before the column "
                + "existed.", example = "42", nullable = true)
        Long projectId,

        @Schema(description = "Project name. Null whenever projectId is, and also on a project that "
                + "has no name recorded.", example = "Tower B fit-out", nullable = true)
        String projectName,

        @Schema(description = "Storage location the received quantities were booked into. Null where "
                + "the receipt was not booked into one.", example = "7", nullable = true)
        Long storageLocationId,

        @Schema(description = "Storage location name. Null whenever storageLocationId is.",
                example = "Site A main store", nullable = true)
        String storageLocationName,

        @Schema(description = "Received line items. Null rather than an empty array when the receipt "
                + "has no lines: the mapper clears an empty list deliberately.", nullable = true)
        List<GrnItemDto> items,

        @Schema(description = "True when this receipt took a material past the quantity its purchase order "
                + "asked for and the excess was acknowledged on the payload.", example = "false")
        boolean overReceiptAcknowledged,

        @Schema(description = "Id of the approved reversal request that undid this document. Null while it stands.",
                example = "12", nullable = true)
        Long reversalId
) {

    /** An empty item list is served as null. */
    public GoodsReceivedNoteDto {
        if (items != null && items.isEmpty()) {
            items = null;
        }
    }
}
