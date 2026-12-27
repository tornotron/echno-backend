package org.tornotron.echno_backend.wbs;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.wbs.dto.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/project/{projectId}/wbs")
@Validated
@Tag(
        name = "WBS Elements",
        description = "Work breakdown structure elements for a project, arranged as a tree of phases and "
                + "activities such as Foundation Works or RCC Column Casting - Block A. Endpoints cover "
                + "creating a single element or a batch, reading the tree or a flat list, updating and "
                + "deleting an element, moving an element under a different parent, and recalculating "
                + "rolled-up cost and progress. Any member of the tenant reads; the system-admin and "
                + "project-manager roles change the schedule."
)
public class WbsElementController {

    private final WbsElementService service;
    private final WbsImportService importService;
    private static final Logger logger = LoggerFactory.getLogger(WbsElementController.class);

    public WbsElementController(WbsElementService service, WbsImportService importService) {
        this.service = service;
        this.importService = importService;
    }

    @PostMapping
    @PreAuthorize("@access.can('wbs', 'create')")
    @Operation(
            summary = "Create a WBS element",
            description = "Creates a single work breakdown structure element under the given project, "
                    + "for example \"RCC Column Casting - Block A\" with wbsCode \"1.2.3\". Pass parentId "
                    + "to nest the element under an existing one; the wbsCode must be unique within the "
                    + "project."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "WBS element created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The request body failed validation, or the parent element belongs to a different project"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project, or no parent element, with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "wbsCode already exists in this project")
    })
    public ResponseEntity<WbsElementDto> createWbsElement(
            @PathVariable Long projectId,
            @Valid @RequestBody WbsElementCreationDto dto) {
        WbsElementDto created = service.createWbsElement(projectId, dto);
        logger.info("WBS element created with id: {}", created.getId());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/bulk")
    @PreAuthorize("@access.can('wbs', 'create')")
    @Operation(
            summary = "Bulk create WBS elements",
            description = "Creates a batch of work breakdown structure elements under the given project "
                    + "in one call, for example seeding \"Foundation Works\", \"Electrical First Fix\" and "
                    + "their sub-activities together. Each entry is created the same way as the single "
                    + "create endpoint and is validated the same way."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "WBS elements created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The elements list is missing or one entry failed validation, or a parent element belongs to a different project"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project, or no parent element, with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "wbsCode already exists in this project for one of the entries")
    })
    public ResponseEntity<List<WbsElementDto>> bulkCreateWbsElements(
            @PathVariable Long projectId,
            @Valid @RequestBody WbsBulkCreateDto dto) {
        List<WbsElementDto> created = service.bulkCreateWbsElements(projectId, dto);
        logger.info("Bulk created {} WBS elements for project {}", created.size(), projectId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('wbs', 'create')")
    @Operation(
            summary = "Preview a WBS import from Excel",
            description = "Reads an .xlsx sheet with the columns WBS code, Level, Element, Package, Done by, "
                    + "Schedule ID and Budget (only WBS code and Element are required) and answers, row by row, "
                    + "whether importing it would create or update an element and what is wrong with it. "
                    + "Writes nothing."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The sheet was read; problems in it are in the body"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "No file, or a file larger than 5 MB"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization")
    })
    public ResponseEntity<WbsImportPreviewDto> previewWbsImport(@PathVariable Long projectId,
                                                                @RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(importService.preview(projectId, file));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('wbs', 'create')")
    @Operation(
            summary = "Import a WBS from Excel",
            description = "Imports the same sheet the preview reads. A row whose WBS code is new creates an "
                    + "element under the code one level up (1.2.3 under 1.2); a row whose code exists updates the "
                    + "filled cells only. Empty cells never clear a value, elements missing from the sheet are "
                    + "kept, and existing elements are not moved, so importing the same sheet again changes "
                    + "nothing. A sheet with any problem is refused whole."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The sheet was imported"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "No file, a file larger than 5 MB, or a sheet with problems; nothing was written"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "A Schedule ID was taken while the sheet was being imported")
    })
    public ResponseEntity<WbsImportPreviewDto> importWbs(@PathVariable Long projectId,
                                                         @RequestPart("file") MultipartFile file) {
        WbsImportPreviewDto result = importService.importSheet(projectId, file);
        logger.info("WBS import into project {}: {} created, {} updated", projectId,
                result.createCount(), result.updateCount());
        return ResponseEntity.ok(result);
    }

    @GetMapping("/tree")
    @PreAuthorize("@access.canOn(#projectId, 'wbs', 'read')")
    @Operation(
            summary = "Get the WBS tree",
            description = "Returns the project's work breakdown structure as a tree, starting from the "
                    + "root elements with their children nested underneath in sort order. The root elements are "
                    + "paged, each with its whole subtree; with no page size named, a page holds up to 500 roots."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS tree returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization")
    })
    public ResponseEntity<PageResponse<WbsElementDto>> getWbsTree(@PathVariable Long projectId, @Valid PageQueryLookup page) {
        List<WbsElementDto> tree = service.getWbsTree(projectId);
        return ResponseEntity.ok(PageResponse.ofList(tree, page));
    }

    @GetMapping
    @PreAuthorize("@access.canOn(#projectId, 'wbs', 'read')")
    @Operation(
            summary = "List WBS elements",
            description = "Returns every WBS element in the project as a flat list ordered by wbsCode, "
                    + "without the parent/child nesting used by the tree endpoint."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS elements returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization")
    })
    public ResponseEntity<PageResponse<WbsElementFlatDto>> getWbsFlatList(@PathVariable Long projectId, @Valid PageQueryLookup page) {
        List<WbsElementFlatDto> elements = service.getWbsFlatList(projectId);
        return ResponseEntity.ok(PageResponse.ofList(elements, page));
    }

    @GetMapping("/{elementId}")
    @PreAuthorize("@access.canOn(#projectId, 'wbs', 'read')")
    @Operation(
            summary = "Get a WBS element by id",
            description = "Returns a single WBS element and its children, for example the \"Foundation "
                    + "Works\" node together with its \"Excavation\" and \"PCC\" sub-elements."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS element found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No WBS element with the given id in this organization")
    })
    public ResponseEntity<WbsElementDto> getWbsElementById(@PathVariable Long projectId,
                                                            @PathVariable Long elementId) {
        WbsElementDto element = service.getWbsElementById(projectId, elementId);
        return ResponseEntity.ok(element);
    }

    @PutMapping("/{elementId}")
    @PreAuthorize("@access.can('wbs', 'edit')")
    @Operation(
            summary = "Update a WBS element",
            description = "Applies a partial update to a WBS element: only the fields present in the "
                    + "request body are changed. Setting progress is only allowed on a leaf element; "
                    + "setting it on a leaf recalculates the progress rolled up to its ancestors."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS element updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The request body failed validation, or progress was set on an element that is not a leaf"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No WBS element with the given id in this organization")
    })
    public ResponseEntity<WbsElementDto> updateWbsElement(@PathVariable Long projectId,
                                                           @PathVariable Long elementId,
                                                           @Valid @RequestBody WbsElementUpdateDto dto) {
        WbsElementDto updated = service.updateWbsElement(projectId, elementId, dto);
        logger.info("WBS element updated with id: {}", elementId);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/{elementId}")
    @PreAuthorize("@access.can('wbs', 'delete')")
    @Operation(
            summary = "Delete a WBS element",
            description = "Deletes the WBS element with the given id. If it was the last remaining child "
                    + "of its parent, the parent is marked as a leaf again and its progress is "
                    + "recalculated."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS element deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No WBS element with the given id in this organization")
    })
    public ResponseEntity<ApiResponse> deleteWbsElement(@PathVariable Long projectId,
                                                         @PathVariable Long elementId) {
        service.deleteWbsElement(projectId, elementId);
        logger.info("WBS element deleted with id: {}", elementId);
        return ResponseEntity.ok(new ApiResponse("WBS element with id: " + elementId + " deleted"));
    }

    @PostMapping("/{elementId}/move")
    @PreAuthorize("@access.can('wbs', 'edit')")
    @Operation(
            summary = "Move a WBS element",
            description = "Reparents a WBS element under a different parent (or to the project root when "
                    + "newParentId is omitted), and optionally reassigns its wbsCode and sortOrder in the "
                    + "same call. Levels are recalculated down through the element's own descendants."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS element moved"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The new parent belongs to a different project, or the move would place the element under its own descendant"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No WBS element, or no new parent element, with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "newWbsCode already exists in this project on a different element")
    })
    public ResponseEntity<WbsElementDto> moveWbsElement(@PathVariable Long projectId,
                                                         @PathVariable Long elementId,
                                                         @Valid @RequestBody WbsMoveDto dto) {
        WbsElementDto moved = service.moveWbsElement(projectId, elementId, dto);
        logger.info("WBS element moved with id: {}", elementId);
        return ResponseEntity.ok(moved);
    }

    @GetMapping("/leaves")
    @PreAuthorize("@access.canOn(#projectId, 'wbs', 'read')")
    @Operation(
            summary = "List leaf WBS elements",
            description = "Returns the leaf elements of the project's WBS, the elements with no children, "
                    + "ordered by wbsCode. These are the elements progress can be set on directly."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Leaf WBS elements returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization")
    })
    public ResponseEntity<PageResponse<WbsElementFlatDto>> getLeafElements(@PathVariable Long projectId, @Valid PageQueryLookup page) {
        List<WbsElementFlatDto> leaves = service.getLeafElements(projectId);
        return ResponseEntity.ok(PageResponse.ofList(leaves, page));
    }

    @PostMapping("/{elementId}/recalculate")
    @PreAuthorize("@access.can('wbs', 'edit')")
    @Operation(
            summary = "Recalculate a WBS element",
            description = "Recomputes the actual cost and progress of a non-leaf WBS element from its "
                    + "descendants, cost by summing and progress by weighted average, and saves the "
                    + "result."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "WBS element recalculated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No WBS element with the given id in this organization")
    })
    public ResponseEntity<WbsElementDto> recalculateElement(@PathVariable Long projectId,
                                                             @PathVariable Long elementId) {
        WbsElementDto recalculated = service.recalculateElement(projectId, elementId);
        logger.info("WBS element recalculated with id: {}", elementId);
        return ResponseEntity.ok(recalculated);
    }

    @GetMapping("/schedule")
    @PreAuthorize("@access.canOn(#projectId, 'wbs', 'read')")
    @Operation(
            summary = "Get the project schedule",
            description = "Returns every WBS element of the project as a flat row ordered by wbsCode, with "
                    + "planned, actual and forecast dates, the milestone flag, the responsible employee or "
                    + "sub-contractor by name, and the delay in days, together with every dependency link. "
                    + "Nothing is rescheduled by this read; delay is worked out against the planned finish."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Schedule returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id in this organization")
    })
    public ResponseEntity<WbsScheduleDto> getSchedule(@PathVariable Long projectId) {
        return ResponseEntity.ok(service.getSchedule(projectId));
    }

    @PostMapping("/dependencies")
    @PreAuthorize("@access.can('wbs', 'edit')")
    @Operation(
            summary = "Link two activities",
            description = "Records that one activity depends on another in the same project, finish-to-start "
                    + "by default, with an optional lag in days. A link that would close a loop is refused. "
                    + "No date moves because of the link."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Link recorded"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The body failed validation, the two ids are the same activity, or the link would close a loop"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project, or no such activity in this project"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The two activities are already linked")
    })
    public ResponseEntity<WbsDependencyDto> addDependency(@PathVariable Long projectId,
                                                          @Valid @RequestBody WbsDependencyCreationDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addDependency(projectId, dto));
    }

    @DeleteMapping("/dependencies/{dependencyId}")
    @PreAuthorize("@access.can('wbs', 'edit')")
    @Operation(summary = "Remove a link between two activities",
            description = "Removes the dependency only; both activities stay on the schedule.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Link removed"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the WBS and schedule"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No such link in this project")
    })
    public ResponseEntity<ApiResponse> removeDependency(@PathVariable Long projectId, @PathVariable Long dependencyId) {
        service.removeDependency(projectId, dependencyId);
        return ResponseEntity.ok(new ApiResponse("Dependency with id: " + dependencyId + " removed"));
    }
}
