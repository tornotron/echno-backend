package org.tornotron.echno_backend.inventoryTransaction;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.inventoryTransaction.dto.InventoryMaterialStockDto;
import org.tornotron.echno_backend.inventoryTransaction.dto.InventoryTransactionDto;
import org.tornotron.echno_backend.inventoryTransaction.dto.MaterialLocationStockDto;
import org.tornotron.echno_backend.inventoryTransaction.dto.MaterialMovementHistoryDto;
import org.tornotron.echno_backend.inventoryTransaction.dto.TaskMaterialUsageDto;
import org.tornotron.echno_backend.inventoryTransaction.enums.InventoryTransactionType;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/inventory-transactions/web")
@Tag(
        name = "Inventory Transactions (Web)",
        description = "Movements of material stock, such as receipts, issues and usage, together with derived stock "
                + "levels by storage location or material. This is the web-console API for the current tenant, "
                + "and every endpoint is read-only: fetching a transaction, browsing and filtering by material, "
                + "project, type, date range, storage location or task, and reading current stock and task "
                + "usage totals. Access is split by what a read is anchored to. A read that names a material, a "
                + "storage location, a project or a task is open to the system-admin and project-manager roles, "
                + "because a project manager raises and approves stock adjustments and approving one writes the "
                + "ADJUST rows carrying the reason the stock moved; all four of those objects are already "
                + "readable by a project manager, so a ledger read anchored to one of them shows the movements "
                + "behind something the caller can already open. The four listings that name nothing and range "
                + "over the whole organization stay closed to a project manager: the unpaginated and paginated "
                + "listings of every transaction, the listing by transaction type and the listing by date range. "
                + "Those are the movement report rather than the history behind a document, and no part of the "
                + "stock-adjustment workflow reaches them. The store-keeper role reads all of it, anchored or "
                + "not, because this ledger is the record of the receipts, issues and transfers a storekeeper "
                + "posts and answering for it means being able to read it back."
)
public class InventoryTransactionControllerWeb {
    private final InventoryTransactionService inventoryTransactionService;
    private final InventoryService inventoryService;

    public InventoryTransactionControllerWeb(InventoryTransactionService inventoryTransactionService,
                                             InventoryService inventoryService) {
        this.inventoryTransactionService = inventoryTransactionService;
        this.inventoryService = inventoryService;
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "Get an inventory transaction by id",
            description = "Returns a single inventory transaction."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transaction found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No inventory transaction with the given id")
    })
    public ResponseEntity<InventoryTransactionDto> getTransactionById(@PathVariable Long id) {
        InventoryTransactionDto transaction = inventoryTransactionService.getTransactionById(id);
        return ResponseEntity.ok(transaction);
    }

    @GetMapping
    @PreAuthorize("@access.can('inventory', 'read-ledger')")
    @Operation(
            summary = "List inventory transactions",
            description = "Returns the organization's inventory transactions one page at a time, latest movement first. With no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the whole stock ledger")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getAllTransactions(
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getAllTransactions(
                pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/all")
    @PreAuthorize("@access.can('inventory', 'read-ledger')")
    @Operation(
            summary = "List inventory transactions (paged)",
            description = "Returns a single page of inventory transactions controlled by the pageNo and pageSize parameters."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the whole stock ledger")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getAllTransactionsPaginated(
            @Valid @ParameterObject PageQuery pageQuery
    ) {
        Page<InventoryTransactionDto> transactions = inventoryTransactionService.getAllTransactions(pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(transactions));
    }

    @GetMapping("/material/{materialId}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "List inventory transactions for a material",
            description = "Returns the inventory transactions recorded for the given material. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByMaterial(
            @PathVariable Long materialId,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByMaterial(
                materialId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/material/{materialId}/history")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "Get a material's movement history (timeline, paged)",
            description = "Returns the material's stock movements as a timeline, oldest movement first, "
                    + "one page at a time. Each entry carries the storage location, project, movement type "
                    + "and its stock direction, the quantity changed, the stock level either side of it, the "
                    + "timestamp, the source reference and the employee who booked it, so the caller can show "
                    + "where the material has been, when, how much, and on whose hand."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of movement-history entries returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<MaterialMovementHistoryDto>> getMaterialMovementHistory(
            @PathVariable Long materialId,
            @Valid @ParameterObject PageQuery pageQuery
    ) {
        Page<MaterialMovementHistoryDto> history = inventoryTransactionService.getMaterialMovementHistory(materialId, pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(history));
    }

    @GetMapping("/project/{projectId}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "List inventory transactions for a project",
            description = "Returns the inventory transactions recorded for the given project. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByProject(
            @PathVariable Long projectId,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByProject(
                projectId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/type/{transactionType}")
    @PreAuthorize("@access.can('inventory', 'read-ledger')")
    @Operation(
            summary = "List inventory transactions by type",
            description = "Returns the inventory transactions of the given transaction type. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The transaction type is not a recognized value"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the whole stock ledger")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByType(
            @PathVariable InventoryTransactionType transactionType,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByType(
                transactionType, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/date-range")
    @PreAuthorize("@access.can('inventory', 'read-ledger')")
    @Operation(
            summary = "List inventory transactions by date range",
            description = "Returns the inventory transactions recorded between the given start and end date-times. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A date parameter is missing or malformed"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the whole stock ledger")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByDateRange(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            @Valid @ParameterObject PageQueryLookup pageQuery
    ) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByDateRange(
                startDate, endDate, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/storage-location/{storageLocationId}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "List inventory transactions for a storage location",
            description = "Returns the inventory transactions recorded at the given storage location. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByStorageLocation(
            @PathVariable Long storageLocationId,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByStorageLocation(
                storageLocationId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/storage-location/{storageLocationId}/material/{materialId}/project/{projectId}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "List inventory transactions for a location, material and project",
            description = "Returns the inventory transactions matching the given storage location, material and project, one page at a time. With no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByStorageLocationMaterialAndProject(
            @PathVariable Long storageLocationId,
            @PathVariable Long materialId,
            @PathVariable Long projectId,
            @Valid @ParameterObject PageQueryLookup pageQuery
    ) {
        return ResponseEntity.ok(PageResponse.ofList(inventoryTransactionService
                .getTransactionsByStorageLocationMaterialAndProject(storageLocationId, materialId, projectId),
                pageQuery));
    }

    @GetMapping("/storage-location/{storageLocationId}/stock")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "Get stock at a storage location",
            description = "Returns the current material stock levels at the given storage location."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Stock returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<InventoryMaterialStockDto> getStockByStorageLocation(
            @PathVariable Long storageLocationId) {
        InventoryMaterialStockDto stock = inventoryService.getStockByStorageLocation(storageLocationId);
        return ResponseEntity.ok(stock);
    }

    @GetMapping("/material/{materialId}/stock")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "Get stock for a material",
            description = "Returns the current stock levels of the given material across storage locations."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Stock returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<MaterialLocationStockDto> getStockByMaterial(
            @PathVariable Long materialId) {
        MaterialLocationStockDto stock = inventoryService.getStockByMaterial(materialId);
        return ResponseEntity.ok(stock);
    }

    @GetMapping("/task/{taskId}")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "List inventory transactions for a task",
            description = "Returns the inventory transactions recorded for the given task. One page at a time, latest movement first; with no page size named, up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Inventory transactions returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<InventoryTransactionDto>> getTransactionsByTask(
            @PathVariable Long taskId,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.of(inventoryTransactionService.getTransactionsByTask(
                taskId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/project/{projectId}/task-summary")
    @PreAuthorize("@access.can('inventory', 'read')")
    @Operation(
            summary = "Get task material usage summary for a project",
            description = "Returns a per-task summary of material usage for the given project, one page of tasks at a time. With no page size named, a page holds up to 500 tasks."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Task material usage summary returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read inventory")
    })
    public ResponseEntity<PageResponse<TaskMaterialUsageDto>> getTaskMaterialUsageSummary(
            @PathVariable Long projectId,
            @Valid @ParameterObject PageQueryLookup pageQuery) {
        return ResponseEntity.ok(PageResponse.ofList(
                inventoryTransactionService.getTaskMaterialUsageSummary(projectId), pageQuery));
    }

}
