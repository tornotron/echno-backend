package org.tornotron.echno_backend.modules.inspections.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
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
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.modules.inspections.InspectionsModule;
import org.tornotron.echno_backend.modules.inspections.ObservationReviewStatus;
import org.tornotron.echno_backend.modules.inspections.api.ObservationSource;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateObservationRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.ObservationDto;
import org.tornotron.echno_backend.modules.inspections.dtos.ObservationListFilter;
import org.tornotron.echno_backend.modules.inspections.dtos.ReviewObservationRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.ReviewBatchRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.ReviewBatchResponse;
import org.tornotron.echno_backend.modules.inspections.service.DetectionVisibility;
import org.tornotron.echno_backend.modules.inspections.service.ObservationBatchReviewService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationEvidenceService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationService;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequireSubscription(feature = InspectionsModule.FEATURE_KEY)
@RequestMapping("/api/v1/inspections/web/observations")
@RequiredArgsConstructor
@Tag(
        name = "Observations",
        description = "Findings on site, from a person, a model or a device, each with a persistent id "
                + "from the moment it is recorded. A human observation is accepted on creation; a "
                + "machine one waits in the pending queue for a reviewer to accept, modify or reject it "
                + "and link what it became: a check-item result, a defect, or an inspection. Tenant scoped."
)
public class ObservationControllerWeb {

    private final ObservationService service;
    private final ObservationEvidenceService evidenceService;
    private final DetectionVisibility detectionVisibility;
    private final ObservationBatchReviewService batchReviewService;

    @PostMapping
    @PreAuthorize("@access.can('inspections', 'create')")
    @Operation(summary = "Record an observation",
            description = "Records a finding by the signed-in inspector. Created accepted, with the caller "
                    + "as reporter and reviewer; a supervisor may still reject it later.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Observation recorded"),
            @ApiResponse(responseCode = "400", description = "Validation failed on the request body"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection, spatial node or attachment with the given id in the current tenant")
    })
    public ResponseEntity<ObservationDto> create(@Valid @RequestBody CreateObservationRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(req));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.can('inspections', 'read') and @detectionVisibility.maySee(#id)")
    @Operation(summary = "Read an observation",
            description = "Returns the observation with its active regions. includeRetiredRegions=true also returns "
                    + "the regions a review replaced or removed, so a corrected box can be shown beside the original.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Observation returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No observation with the given id in the current tenant")
    })
    public ObservationDto read(@PathVariable UUID id,
                               @RequestParam(defaultValue = "false") boolean includeRetiredRegions) {
        return service.findById(id, includeRetiredRegions);
    }

    @GetMapping
    @PreAuthorize("@access.can('inspections', 'read')")
    @Operation(summary = "List observations",
            description = "Paged, filtered by project, review status, source, inspection, site structure "
                    + "subtree and observed-at window, and by model name and version, category (repeatable, reads as the "
                    + "class for a model's finding), confidence range, whether it has active regions, and the image a "
                    + "region is on. sort=confidence,asc or desc orders by confidence. The pending queue is "
                    + "reviewStatus=pending. A model's detections "
                    + "are listed only for a caller with a role in echno.security.inspection.detection-read-roles.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of observations returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections")
    })
    public PageResponse<ObservationDto> list(@RequestParam(required = false) Long projectId,
                                     @RequestParam(required = false) ObservationReviewStatus reviewStatus,
                                     @RequestParam(required = false) ObservationSource source,
                                     @RequestParam(required = false) UUID inspectionId,
                                     @RequestParam(required = false) UUID spatialNodeId,
                                     @RequestParam(required = false)
                                     @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
                                     @RequestParam(required = false)
                                     @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
                                     @RequestParam(required = false) String modelName,
                                     @RequestParam(required = false) String modelVersion,
                                     @RequestParam(required = false) List<String> category,
                                     @RequestParam(required = false) BigDecimal minConfidence,
                                     @RequestParam(required = false) BigDecimal maxConfidence,
                                     @RequestParam(required = false) Boolean hasRegions,
                                     @RequestParam(required = false) Long attachmentId,
                                     Pageable pageable) {
        return PageResponse.of(service.findAll(new ObservationListFilter(projectId, reviewStatus, source, inspectionId, spatialNodeId,
                from, to, detectionVisibility.callerMaySeeDetections(), modelName, modelVersion, category, minConfidence,
                maxConfidence, hasRegions, attachmentId), pageable));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("@access.can('inspections', 'approve') and @detectionVisibility.maySee(#id)")
    @Operation(summary = "Decide on a pending observation",
            description = "Accept, modify or reject. Accept and modify link the outcome: mark a check item, "
                    + "create or attach a defect, or confirm an inspection. Modify stores the reviewer's "
                    + "edits as a diff and leaves the proposal as the producer wrote it; region edits retire the "
                    + "producer's rows and insert the reviewer's. Reject needs a note, and a rejectReason when the "
                    + "observation has producer regions. One decision per observation.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Decision recorded"),
            @ApiResponse(responseCode = "400", description = "Reject without a note or a required rejectReason, modify without changes, an invalid region edit, or an incomplete outcome"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No observation, check item, defect or inspection with the given id"),
            @ApiResponse(responseCode = "409", description = "The observation has already been reviewed")
    })
    public ObservationDto review(@PathVariable UUID id, @Valid @RequestBody ReviewObservationRequest req) {
        return service.review(id, req);
    }

    @PostMapping("/review-batch")
    @PreAuthorize("@access.can('inspections', 'approve')")
    @Operation(summary = "Decide on many pending observations",
            description = "Accept with no outcome, or reject with one reason and one note, for up to 100 ids the "
                    + "reviewer has seen. Results come back per id and each is its own transaction. Every reviewed row "
                    + "and its event carry the batch id. MODIFY and any other outcome stay in the single-item review.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Per-observation results returned"),
            @ApiResponse(responseCode = "400", description = "MODIFY, or the envelope is empty or over its limits; nothing was written"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections")
    })
    public ReviewBatchResponse reviewBatch(@Valid @RequestBody ReviewBatchRequest req) {
        return batchReviewService.review(req, detectionVisibility.callerMaySeeDetections());
    }

    @GetMapping("/{id}/evidence")
    @PreAuthorize("@access.can('inspections', 'read') and @detectionVisibility.maySee(#id)")
    @Operation(summary = "List an observation's evidence",
            description = "The observation's own uploads, then every other image one of its regions is drawn on, "
                    + "each once, with a presigned download URL."
                    + " One page at a time; with no page size named, a page holds up to 500 files.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Evidence returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No observation with the given id in the current tenant")
    })
    public PageResponse<AttachmentDto> readEvidence(@PathVariable UUID id, @Valid PageQueryLookup page) {
        return PageResponse.ofList(evidenceService.list(id), page);
    }

    @PostMapping("/{id}/evidence/presign")
    @PreAuthorize("@access.can('inspections', 'create') and @detectionVisibility.maySee(#id)")
    @Operation(summary = "Presign evidence uploads for an observation",
            description = "Step one of the direct-to-storage path, as for inspection evidence.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Presigned upload URLs returned"),
            @ApiResponse(responseCode = "400", description = "A file was declared twice, or is already attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No observation with the given id in the current tenant")
    })
    public List<PresignedUpload> presignEvidence(@PathVariable UUID id, @RequestBody List<UploadRequest> uploads) {
        return evidenceService.presign(id, uploads);
    }

    @PostMapping("/{id}/evidence/register")
    @PreAuthorize("@access.can('inspections', 'create') and @detectionVisibility.maySee(#id)")
    @Operation(summary = "Register presigned evidence uploads for an observation",
            description = "Step two of the direct-to-storage path: confirms the keys once each object is "
                    + "verified present in storage.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Evidence registered"),
            @ApiResponse(responseCode = "400", description = "A referenced object is missing from storage, or its key was not presigned for this observation"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No observation with the given id in the current tenant")
    })
    public ResponseEntity<List<AttachmentDto>> registerEvidence(@PathVariable UUID id,
                                                                @RequestBody List<RegisterUploadRequest> uploads) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evidenceService.register(id, uploads));
    }
}
