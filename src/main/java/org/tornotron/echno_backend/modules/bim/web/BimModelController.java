package org.tornotron.echno_backend.modules.bim.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.modules.bim.BimModule;
import org.tornotron.echno_backend.modules.bim.dto.BimElementDto;
import org.tornotron.echno_backend.modules.bim.dto.BimImportJobDto;
import org.tornotron.echno_backend.modules.bim.dto.BimModelDto;
import org.tornotron.echno_backend.modules.bim.dto.BimModelVersionDto;
import org.tornotron.echno_backend.modules.bim.dto.BimHierarchyProposalDto;
import org.tornotron.echno_backend.modules.bim.dto.ConfirmBimHierarchyRequest;
import org.tornotron.echno_backend.modules.bim.dto.CreateBimModelRequest;
import org.tornotron.echno_backend.modules.bim.hierarchy.BimHierarchyService;
import org.tornotron.echno_backend.modules.bim.dto.MergeBimElementRequest;
import org.tornotron.echno_backend.modules.bim.dto.BimSourceUploadDto;
import org.tornotron.echno_backend.modules.bim.dto.BimTileManifestDto;
import org.tornotron.echno_backend.modules.bim.dto.PresignBimSourceRequest;
import org.tornotron.echno_backend.modules.bim.service.BimTileService;
import org.tornotron.echno_backend.modules.bim.service.BimUploadService;
import org.tornotron.echno_backend.modules.bim.service.BimElementService;
import org.tornotron.echno_backend.modules.bim.service.BimModelService;

/**
 * Models, versions, elements and jobs. One surface under {@code /api/v1/bim}: new
 * controllers follow the collapsed shape, so there is no {@code /web} twin.
 */
@RestController
@RequestMapping("/api/v1/bim")
@RequireSubscription(feature = BimModule.FEATURE_KEY)
@RequiredArgsConstructor
@Tag(name = "BIM Models",
        description = "IFC models per project, their versions, the element table that keeps an IFC "
                + "GlobalId stable across re-imports, and the worker jobs that import them. All "
                + "endpoints are tenant scoped and gated on the BIM module.")
public class BimModelController {

    private final BimModelService service;
    private final BimElementService elementService;
    private final BimHierarchyService hierarchyService;
    private final BimUploadService uploadService;
    private final BimTileService tileService;

    @GetMapping("/projects/{projectId}/models")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "List the BIM models of a project, each with its versions newest first",
            description = "Returns every model of the project, oldest model first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The models"),
            @ApiResponse(responseCode = "404", description = "No such project in the current tenant")
    })
    public List<BimModelDto> listForProject(@PathVariable Long projectId) {
        return service.listForProject(projectId);
    }

    @PostMapping("/projects/{projectId}/models")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Register a BIM model on a project",
            description = "Creates the model record on the project, with no file yet. The name must be unused on the project.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Model created"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such project in the current tenant"),
            @ApiResponse(responseCode = "409", description = "A model of that name already exists on the project")
    })
    public ResponseEntity<BimModelDto> create(@PathVariable Long projectId,
                                              @Valid @RequestBody CreateBimModelRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(projectId, req));
    }

    @GetMapping("/models/{modelId}")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Get a BIM model with its versions",
            description = "Returns the model and its versions.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The model"),
            @ApiResponse(responseCode = "404", description = "No such model in the current tenant")
    })
    public BimModelDto get(@PathVariable UUID modelId) {
        return service.get(modelId);
    }

    @GetMapping("/models/{modelId}/versions/{versionId}")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Get one version of a model",
            description = "Returns one version of the model, including its import status.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The version"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public BimModelVersionDto getVersion(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return service.getVersion(modelId, versionId);
    }

    @PostMapping("/models/{modelId}/versions/presign")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Start an IFC upload: create the next version and presign the PUT for its source file",
            description = "The browser PUTs the file straight to the object store at the returned URL (the file never "
                    + "passes through the API), then calls register. Files over the cap (1 GB by default) are refused "
                    + "with a message to split the model by building.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Version created and upload URL issued"),
            @ApiResponse(responseCode = "400", description = "Not an IFC, or over the size cap"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such model in the current tenant")
    })
    public ResponseEntity<BimSourceUploadDto> presignSource(@PathVariable UUID modelId,
                                                            @Valid @RequestBody PresignBimSourceRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(uploadService.presignSource(modelId, req));
    }

    @PostMapping("/models/{modelId}/versions/{versionId}/register")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Finish an IFC upload: verify the object is in storage, file it as an attachment, queue the import",
            description = "Call after uploading the file to the issued link. The version must still be in the uploaded state.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The version, now QUEUED for the worker"),
            @ApiResponse(responseCode = "400", description = "The object is not in storage, or the version was already registered"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public BimModelVersionDto registerSource(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return uploadService.registerSource(modelId, versionId);
    }

    @GetMapping("/models/{modelId}/versions/{versionId}/tiles")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Presigned GET URLs for a READY version's glTF tiles, one per storey plus the coarse model",
            description = "URLs are short-lived and signed for keys under this version's prefix only; the viewer "
                    + "fetches the floors it opens straight from the object store.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The tile manifest"),
            @ApiResponse(responseCode = "400", description = "The version is not READY"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public BimTileManifestDto tiles(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return tileService.manifest(modelId, versionId);
    }

    @GetMapping("/models/{modelId}/elements")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Page through the elements of a model",
            description = "Filter by storey GlobalId to load one floor. Retired elements (present in an "
                    + "earlier version, missing from the latest) are excluded unless asked for.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "A page of elements"),
            @ApiResponse(responseCode = "404", description = "No such model in the current tenant")
    })
    public PageResponse<BimElementDto> listElements(@PathVariable UUID modelId,
                                          @RequestParam(required = false) String storeyGlobalId,
                                          @RequestParam(defaultValue = "false") boolean includeRetired,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "200") int size) {
        return service.listElements(modelId, storeyGlobalId, includeRetired, page, size);
    }

    @GetMapping("/elements/{elementId}")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Get one element by its Echno id",
            description = "Returns the element imported from the IFC file.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The element"),
            @ApiResponse(responseCode = "404", description = "No such element in the current tenant")
    })
    public BimElementDto getElement(@PathVariable UUID elementId) {
        return service.getElement(elementId);
    }

    @GetMapping("/versions/{versionId}/elements/by-guid/{globalId}")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Get one element by its IFC GlobalId within a model version",
            description = "Resolves the element the viewer is looking at without paging its storey. "
                    + "The element must have been present in the given version: one first seen "
                    + "later, or last seen earlier, reads as absent.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The element"),
            @ApiResponse(responseCode = "404", description = "No such version in the current tenant, or no element "
                    + "with that GlobalId in it")
    })
    public BimElementDto getElementByGlobalId(@PathVariable UUID versionId, @PathVariable String globalId) {
        return service.getElementByGlobalId(versionId, globalId);
    }

    @PostMapping("/elements/{elementId}/merge")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Merge a retired element into the element that replaced it",
            description = "For a GlobalId an authoring tool regenerated: the retired row's construction "
                    + "element moves to the target, the spatial node's bimElementGuid follows, and the "
                    + "retired row records what it was merged into.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The target element with the carried link"),
            @ApiResponse(responseCode = "400", description = "Source not retired, target retired or merged, different models, or both linked"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such element in the current tenant")
    })
    public BimElementDto merge(@PathVariable UUID elementId, @Valid @RequestBody MergeBimElementRequest req) {
        return elementService.merge(elementId, req);
    }

    @GetMapping("/models/{modelId}/versions/{versionId}/hierarchy/proposal")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "The site structure proposed from this version's IFC containment",
            description = "Building > Floor > Zone > Element from IfcBuilding, IfcBuildingStorey and IfcSpace, with "
                    + "the construction elements under each. Entries carrying matchedNodeId already have a spatial "
                    + "node with that GlobalId. Nothing exists in the site structure until confirmed.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The proposal"),
            @ApiResponse(responseCode = "404", description = "No such version, or its import has not produced a proposal yet")
    })
    public BimHierarchyProposalDto getHierarchyProposal(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return hierarchyService.get(modelId, versionId);
    }

    @PostMapping("/models/{modelId}/versions/{versionId}/hierarchy/proposal")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Rebuild the proposal from the stored structure, picking up nodes created since",
            description = "Recomputes the proposed site structure for the version without importing the file again.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The rebuilt proposal"),
            @ApiResponse(responseCode = "400", description = "The version is not READY"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public BimHierarchyProposalDto regenerateHierarchyProposal(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return hierarchyService.regenerate(modelId, versionId);
    }

    @PostMapping("/models/{modelId}/versions/{versionId}/hierarchy/confirm")
    @PreAuthorize("@access.can('bim', 'approve')")
    @Operation(summary = "Confirm the proposal into the project's site structure",
            description = "Creates the buildings, floors, zones and elements that have no node yet, matches the "
                    + "ones that do by GlobalId, and links each element row to its node. Idempotent: confirming "
                    + "again matches everything the first run created.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The proposal with the confirmation result and refreshed matches"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such version, or no proposal to confirm")
    })
    public BimHierarchyProposalDto confirmHierarchy(@PathVariable UUID modelId, @PathVariable UUID versionId,
                                                    @Valid @RequestBody(required = false) ConfirmBimHierarchyRequest req) {
        return hierarchyService.confirm(modelId, versionId, req);
    }

    @GetMapping("/models/{modelId}/versions/{versionId}/jobs")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "List the import jobs of a version, newest first",
            description = "Returns every import job run for the version.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The jobs"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public List<BimImportJobDto> listJobs(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return service.listJobs(modelId, versionId);
    }

    @PostMapping("/models/{modelId}/versions/{versionId}/jobs")
    @PreAuthorize("@access.can('bim', 'create')")
    @Operation(summary = "Queue (or re-queue after a failure) the worker import of a version",
            description = "Queues the import job for a version whose IFC file is in place. A version that failed can be queued again.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Job queued"),
            @ApiResponse(responseCode = "400", description = "The version is not in a state that can be queued, or a job is already open"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to 3D models"),
            @ApiResponse(responseCode = "404", description = "No such model or version in the current tenant")
    })
    public ResponseEntity<BimImportJobDto> enqueue(@PathVariable UUID modelId, @PathVariable UUID versionId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.enqueueImport(modelId, versionId));
    }

    @GetMapping("/jobs/{jobId}")
    @PreAuthorize("@access.can('bim', 'read')")
    @Operation(summary = "Get an import job",
            description = "Returns the job's state, for following an import.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The job"),
            @ApiResponse(responseCode = "404", description = "No such job in the current tenant")
    })
    public BimImportJobDto getJob(@PathVariable UUID jobId) {
        return service.getJob(jobId);
    }
}
