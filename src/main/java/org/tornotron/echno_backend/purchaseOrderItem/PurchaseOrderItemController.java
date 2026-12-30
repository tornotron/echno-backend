package org.tornotron.echno_backend.purchaseOrderItem;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQuery20;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.purchaseOrderItem.dto.PurchaseOrderItemCreationDto;
import org.tornotron.echno_backend.purchaseOrderItem.dto.PurchaseOrderItemResponseDto;
import org.tornotron.echno_backend.purchaseOrderItem.dto.PurchaseOrderItemUpdateDto;


@RestController
@RequestMapping("/api/v1/purchase-order-items")
@Validated
@Tag(
        name = "Purchase Order Items",
        description = "Line items belonging to a purchase order: the material, ordered and received "
                + "quantities, unit price and totals. Items can be created independently of the parent "
                + "order create call and looked up by purchase order or by material. An item takes its "
                + "order's access: each endpoint needs the purchase-orders permission named for its "
                + "action (read, create, edit or delete), checked on the order the item sits on, and an "
                + "item of an order outside the caller's scope reads as not found. The starting roles "
                + "give read to system-admin, project-manager and store-keeper, who needs the ordered "
                + "quantities to check a delivery against them; create and edit to system-admin and "
                + "project-manager; and delete to system-admin alone."
)
public class PurchaseOrderItemController {

    private final PurchaseOrderItemService purchaseOrderItemService;

    public PurchaseOrderItemController(PurchaseOrderItemService purchaseOrderItemService) {
        this.purchaseOrderItemService = purchaseOrderItemService;
    }

    @PreAuthorize("@access.can('purchase-orders', 'create')")
    @PostMapping
    @Operation(
            summary = "Create a purchase order item",
            description = "Adds a line item to an existing purchase order, naming the material, ordered "
                    + "quantity and unit price."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Purchase order item created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A required field is missing or failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to purchase orders")
    })
    public ResponseEntity<PurchaseOrderItemResponseDto> createPurchaseOrderItem(
            @Valid @RequestBody PurchaseOrderItemCreationDto creationDto) {
        PurchaseOrderItemResponseDto created = purchaseOrderItemService.createPurchaseOrderItem(creationDto);
        return new ResponseEntity<>(created, HttpStatus.CREATED);
    }

    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping("/{id}")
    @Operation(
            summary = "Get a purchase order item by id",
            description = "Returns a single purchase order line item, including ordered and received quantities."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order item found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No purchase order item with the given id")
    })
    public ResponseEntity<PurchaseOrderItemResponseDto> getPurchaseOrderItemById(@PathVariable Long id) {
        PurchaseOrderItemResponseDto item = purchaseOrderItemService.getPurchaseOrderItemById(id);
        return ResponseEntity.ok(item);
    }

    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping
    @Operation(
            summary = "List all purchase order items",
            description = "Returns the purchase order items one page at a time, paged in the database, oldest line first. With no page size named, a page holds up to 500 rows; read totalPages for the rest."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getAllPurchaseOrderItems(
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getPurchaseOrderItemsPaginated(
                page.getPageNo(), page.getPageSize())));
    }

    /**
     * Retrieves a page of purchase order items, chosen by the caller.
     *
     * <p>The counterpart to the capped listing above. That one answers with the first
     * {@link UnpagedResultCap#MAX_ROWS} rows and marks itself when it left some out, but gives a
     * caller no way to ask for the rest. Here the {@link Page} reaches the response, so
     * {@code totalElements}, {@code totalPages} and the page index travel with the content.
     *
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @return A {@link ResponseEntity} containing the page of purchase order items.
     */
    @GetMapping("/paginated")
    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @Operation(
            summary = "List purchase order items, paginated",
            description = "Returns a single page of purchase order items with the paging metadata included. "
                    + "pageSize is clamped to 500."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getPurchaseOrderItemsPaginated(
            @Valid @ParameterObject PageQuery20 pageQuery) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getPurchaseOrderItemsPaginated(pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping("/purchase-order/{purchaseOrderId}")
    @Operation(
            summary = "List items for a purchase order",
            description = "Returns the line items belonging to the given purchase order, for example all "
                    + "items on PO-2026-0042, in the order they were added."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getItemsByPurchaseOrderId(
            @PathVariable Long purchaseOrderId,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getItemsByPurchaseOrderId(
                purchaseOrderId, page.getPageNo(), page.getPageSize())));
    }

    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping("/material/{materialId}")
    @Operation(
            summary = "List items for a material",
            description = "Returns the purchase order line items that order the given material, across "
                    + "all purchase orders, oldest line first."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getItemsByMaterialId(
            @PathVariable Long materialId,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getItemsByMaterialId(
                materialId, page.getPageNo(), page.getPageSize())));
    }

    // The two filtered lists above keep their arrays because echno-core reads them. These are their
    // paged twins for the mobile client, under the same guards.
    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping("/purchase-order/{purchaseOrderId}/paginated")
    @Operation(
            summary = "List items for a purchase order, paginated",
            description = "Returns one page of the line items belonging to the given purchase order, in the "
                    + "order they were added, with the paging metadata included."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "pageNo or pageSize is out of range"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getItemsByPurchaseOrderIdPaginated(
            @PathVariable Long purchaseOrderId,
            @Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getItemsByPurchaseOrderId(
                purchaseOrderId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @PreAuthorize("@access.can('purchase-orders', 'read')")
    @GetMapping("/material/{materialId}/paginated")
    @Operation(
            summary = "List items for a material, paginated",
            description = "Returns one page of the purchase order line items that order the given material, "
                    + "across all purchase orders, oldest line first, with the paging metadata included."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of purchase order items returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "pageNo or pageSize is out of range"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read purchase orders")
    })
    public ResponseEntity<PageResponse<PurchaseOrderItemResponseDto>> getItemsByMaterialIdPaginated(
            @PathVariable Long materialId,
            @Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(PageResponse.of(purchaseOrderItemService.getItemsByMaterialId(
                materialId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @PreAuthorize("@access.can('purchase-orders', 'edit')")
    @PatchMapping
    @Operation(
            summary = "Update a purchase order item",
            description = "Updates a line item's material, ordered quantity, unit price or remarks. The id is read from the request body. The material can only change while nothing has been received against the line."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order item updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation, or the material was changed on a line that has already received stock"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to purchase orders"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No purchase order item with the given id, or the payload names a material that does not exist in this organization")
    })
    public ResponseEntity<PurchaseOrderItemResponseDto> updatePurchaseOrderItem(
            @Valid @RequestBody PurchaseOrderItemUpdateDto updateDto) {
        PurchaseOrderItemResponseDto updated = purchaseOrderItemService.updatePurchaseOrderItem(updateDto);
        return ResponseEntity.ok(updated);
    }

    @PreAuthorize("@access.can('purchase-orders', 'delete')")
    @DeleteMapping("/{id}")
    @Operation(
            summary = "Delete a purchase order item",
            description = "Deletes the purchase order line item with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Purchase order item deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to purchase orders"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No purchase order item with the given id")
    })
    public ResponseEntity<ApiResponse> deletePurchaseOrderItem(@PathVariable Long id) {
        purchaseOrderItemService.deletePurchaseOrderItem(id);
        return ResponseEntity.ok(new ApiResponse("PurchaseOrderItem with id: " + id + " deleted successfully"));
    }
}
