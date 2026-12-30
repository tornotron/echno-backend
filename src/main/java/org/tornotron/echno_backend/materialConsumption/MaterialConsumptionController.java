package org.tornotron.echno_backend.materialConsumption;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.materialConsumption.dto.MaterialConsumptionCreationDto;
import org.tornotron.echno_backend.materialConsumption.dto.MaterialConsumptionDto;
import org.tornotron.echno_backend.materialConsumption.enums.MaterialConsumptionType;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/material-consumptions")
@Validated
@Tag(
        name = "Material Consumptions",
        description = "Records of material drawn out of stock against a project, optionally a storage "
                + "location and a task. Each consumption reduces the material's current stock, so "
                + "creating one checks that sufficient stock is available first. Endpoints cover "
                + "recording a consumption and reading consumptions by id, material, type, date range or task. "
                + "Each endpoint needs the material-consumption permission its /web twin needs: "
                + "material-consumption:create to record one and material-consumption:read for the reads."
)
public class MaterialConsumptionController {

    private final MaterialConsumptionService materialConsumptionService;

    public MaterialConsumptionController(MaterialConsumptionService materialConsumptionService) {
        this.materialConsumptionService = materialConsumptionService;
    }

    @PostMapping
    @PreAuthorize("@access.can('material-consumption', 'create')")
    @Operation(
            summary = "Record a material consumption",
            description = "Records material consumed against a project, and optionally a storage "
                    + "location and task, after checking that enough stock is available at the relevant "
                    + "level."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Consumption recorded"),
            @ApiResponse(responseCode = "400", description = "A field failed validation, such as a missing material id or a non-positive quantity"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to material consumption"),
            @ApiResponse(responseCode = "404", description = "No material, employee, project, storage location or task with the given id"),
            @ApiResponse(responseCode = "409", description = "Insufficient stock at the relevant material, project or storage location for the requested quantity")
    })
    public ResponseEntity<MaterialConsumptionDto> createMaterialConsumption(
            @Valid @RequestBody MaterialConsumptionCreationDto creationDto) {
        MaterialConsumptionDto created = materialConsumptionService.createMaterialConsumption(creationDto);
        return new ResponseEntity<>(created, HttpStatus.CREATED);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "Get a material consumption by id",
            description = "Returns a single material consumption record with its material, project, "
                    + "storage location, task and creator resolved."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumption found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption"),
            @ApiResponse(responseCode = "404", description = "No material consumption with the given id")
    })
    public ResponseEntity<MaterialConsumptionDto> getMaterialConsumptionById(@PathVariable Long id) {
        MaterialConsumptionDto consumption = materialConsumptionService.getMaterialConsumptionById(id);
        return ResponseEntity.ok(consumption);
    }

    @GetMapping
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List all material consumptions",
            description = "Returns the consumption records one page at a time, paged in the database, latest first. With no page size named, a page holds up to 500 rows; read totalPages for the rest."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumptions returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getAllMaterialConsumptions(
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(materialConsumptionService.getAllMaterialConsumptions(
                page.getPageNo(), page.getPageSize())));
    }

    @GetMapping("/all")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List material consumptions, paginated",
            description = "Returns a single page of material consumption records. The pageNo and "
                    + "pageSize parameters control paging."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of consumptions returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getAllMaterialConsumptionsPaginated(
            @Valid @ParameterObject PageQuery pageQuery
    ) {
        Page<MaterialConsumptionDto> consumptions = materialConsumptionService.getAllMaterialConsumptions(pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(consumptions));
    }

    @GetMapping("/material/{materialId}")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List consumptions for a material",
            description = "Returns, one page at a time, every consumption record for the given material, such as all draws "
                    + "of TMT Bar 12mm across every project."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumptions returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption"),
            @ApiResponse(responseCode = "404", description = "No material with the given id")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getConsumptionsByMaterial(
            @PathVariable Long materialId,
            @Valid @ParameterObject PageQuery pageQuery) {
        Page<MaterialConsumptionDto> consumptions = materialConsumptionService.getConsumptionsByMaterial(
                materialId, pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(consumptions));
    }

    @GetMapping("/type/{consumptionType}")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List consumptions by type",
            description = "Returns, one page at a time, every consumption record of the given consumption type, such as "
                    + "wastage or normal usage."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumptions returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getConsumptionsByType(
            @PathVariable MaterialConsumptionType consumptionType,
            @Valid @ParameterObject PageQuery pageQuery) {
        Page<MaterialConsumptionDto> consumptions = materialConsumptionService.getConsumptionsByType(
                consumptionType, pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(consumptions));
    }

    @GetMapping("/date-range")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List consumptions in a date range",
            description = "Returns, one page at a time, every consumption record whose consumption date falls between "
                    + "startDate and endDate, inclusive."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumptions returned"),
            @ApiResponse(responseCode = "400", description = "startDate or endDate is missing or not a valid ISO date-time"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getConsumptionsByDateRange(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            @Valid @ParameterObject PageQuery pageQuery) {
        Page<MaterialConsumptionDto> consumptions = materialConsumptionService.getConsumptionsByDateRange(
                startDate, endDate, pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(consumptions));
    }

    @GetMapping("/task/{taskId}")
    @PreAuthorize("@access.can('material-consumption', 'read')")
    @Operation(
            summary = "List consumptions for a task",
            description = "Returns, one page at a time, every consumption record linked to the given task."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Consumptions returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read material consumption"),
            @ApiResponse(responseCode = "404", description = "No task with the given id")
    })
    public ResponseEntity<PageResponse<MaterialConsumptionDto>> getConsumptionsByTask(
            @PathVariable Long taskId,
            @Valid @ParameterObject PageQuery pageQuery) {
        Page<MaterialConsumptionDto> consumptions = materialConsumptionService.getConsumptionsByTask(
                taskId, pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(consumptions));
    }
}
