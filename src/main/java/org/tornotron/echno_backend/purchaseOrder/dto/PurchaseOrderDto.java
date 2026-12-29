package org.tornotron.echno_backend.purchaseOrder.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.purchaseOrder.enums.PurchaseOrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * A purchase order as it is served. A field without {@code nullable = true} is one the
 * schema, the mapper or the service behind it establishes as always present; see
 * {@code ReviewedResponseSchemas} for which is which.
 */
@Schema(description = "A purchase order with its vendor, indent link, line items and totals.")
public record PurchaseOrderDto(
        @Schema(description = "Purchase order id.", example = "204")
        Long id,

        @Schema(description = "Purchase order number.", example = "PO-2026-0042")
        String poNumber,

        @Schema(description = "Id of the vendor the order is raised against.", example = "12")
        Long vendorId,

        @Schema(description = "Name of the vendor.", example = "Sri Balaji Steel Traders")
        String vendorName,

        @Schema(description = "Id of the indent this order was converted from. Null on an order "
                + "raised directly rather than from an indent.", example = "7", nullable = true)
        Long indentId,

        @Schema(description = "Number of the source indent. Null whenever indentId is.",
                example = "IND-2026-0015", nullable = true)
        String indentNumber,

        @Schema(description = "Id of the project the materials are for. The column permits null. "
                + "Every route the application offers requires a project, so a null here names a row "
                + "that did not come through one, such as a database migrated from before the column "
                + "existed.", example = "3", nullable = true)
        Long projectId,

        @Schema(description = "Name of the project. Null whenever projectId is, and also on a project "
                + "that has no name recorded.", example = "Riverside Towers Phase 2",
                nullable = true)
        String projectName,

        @Schema(description = "Current lifecycle status of the purchase order.", example = "SENT_TO_VENDOR")
        PurchaseOrderStatus status,

        @Schema(description = "Timestamp the purchase order was created.", example = "2026-01-15T10:30:00")
        LocalDateTime createdAt,

        @Schema(description = "Employee who raised the purchase order. Null on rows created before "
                + "the author was recorded, and on any row whose author was not resolved.",
                nullable = true)
        EmployeeDto createdBy,

        @Schema(description = "Date the vendor is expected to deliver by. Null where none was agreed.",
                example = "2026-02-10T00:00:00", nullable = true)
        LocalDateTime expectedDeliveryDate,

        @Schema(description = "Free-text remarks on the order. Null where none were written.",
                example = "Deliver to Perumbavoor site, second gate", nullable = true)
        String remarks,

        @Schema(description = "Line items on the order. Null rather than an empty array when the "
                + "order has no lines: the mapper clears an empty list deliberately.", nullable = true)
        List<PurchaseOrderItemDto> items,

        @Schema(description = "Total value of the purchase order in INR, summed from the line "
                + "totals. The server writes it on every path, seeding zero at creation and treating "
                + "a sum over no lines as zero, so a zero means no priced lines rather than an order "
                + "worth nothing. The column still permits null, so a row written outside the "
                + "application can carry none.", example = "485000.00", nullable = true)
        BigDecimal totalAmount,

        @Schema(description = "Id of the approved reversal request that undid this document. Null while it stands.",
                example = "12", nullable = true)
        Long reversalId
) {

    /** An empty item list is served as null. */
    public PurchaseOrderDto {
        if (items != null && items.isEmpty()) {
            items = null;
        }
    }
}
