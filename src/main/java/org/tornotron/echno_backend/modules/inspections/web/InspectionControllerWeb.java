package org.tornotron.echno_backend.modules.inspections.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.modules.inspections.InspectionsModule;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import org.tornotron.echno_backend.modules.inspections.InspectionType;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.DefectPhotoAnnotationDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionPhotosRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.RecordCheckItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionListFilter;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionStatsDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionSummaryDto;
import org.tornotron.echno_backend.modules.inspections.dtos.ReplaceAnnotationsRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.UpdateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.pdf.InspectionReportPdfService;
import org.tornotron.echno_backend.modules.inspections.service.DefectAnnotationService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionEvidenceService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionReads;
import org.tornotron.echno_backend.modules.inspections.service.InspectionService;
import org.tornotron.echno_backend.pdfGeneration.RenderedReport;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequireSubscription(feature = InspectionsModule.FEATURE_KEY)
@RequestMapping("/api/v1/inspections/web")
@RequiredArgsConstructor
@Tag(
        name = "Inspections",
        description = "Site inspections carried out against a project, covering routine, safety and "
                + "compliance types. An inspection tracks its checklist items, defects, result and status. "
                + "All endpoints are tenant scoped. Reading is open to the project manager, QA engineer, "
                + "safety officer and site engineer; scheduling and recording an inspection is not open "
                + "to the site engineer, who acts on the non-conformances an inspection raises rather "
                + "than carrying it out."
)
public class InspectionControllerWeb {

    private final InspectionService service;
    private final DefectAnnotationService annotationService;
    private final InspectionEvidenceService evidenceService;
    private final InspectionReportPdfService reportService;
    private final InspectionReads reads;

    @PostMapping
    @PreAuthorize("@access.can('inspections', 'create')")
    @Operation(
            summary = "Create an inspection",
            description = "Creates a new inspection for a project, including its checklist items."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Inspection created"),
            @ApiResponse(responseCode = "400", description = "Validation failed on the request body"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No project with the given id in the current tenant")
    })
    public ResponseEntity<InspectionDto> create(@Valid @RequestBody CreateInspectionRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(req));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read') and @inspectionReads.mayReadInspection(#id)")
    @Operation(
            summary = "Get an inspection by id",
            description = "Returns a single inspection including its checklist items and any recorded "
                    + "defects."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Inspection found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public InspectionDto get(@PathVariable UUID id) {
        return service.findById(id);
    }

    @GetMapping
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read')")
    @Operation(
            summary = "List inspections",
            description = "Returns a page of inspections in the current tenant, each with its check "
                    + "items and defects and with the project and inspector named. Every parameter is an "
                    + "optional filter and they narrow together; omitting all of them returns every "
                    + "inspection, subject to paging. For a list screen use /summary, which takes the "
                    + "same parameters and leaves out the check items and defects."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of matching inspections"),
            @ApiResponse(responseCode = "400", description = "from is after to"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections")
    })
    public PageResponse<InspectionDto> list(@RequestParam(required = false) Long projectId,
                                    @RequestParam(required = false) InspectionStatus status,
                                    @RequestParam(required = false) InspectionType type,
                                    @RequestParam(required = false) InspectionCategory category,
                                    @RequestParam(required = false) String trade,
                                    @RequestParam(required = false) UUID tradeId,
                                    @RequestParam(required = false) InspectionResult result,
                                    @Parameter(description = "Site structure node; matches inspections on it and on every node under it.")
                                    @RequestParam(required = false) UUID spatialNodeId,
                                    @Parameter(description = "Case-insensitive match on the inspection number, title or location.")
                                    @RequestParam(required = false) String search,
                                    @Parameter(description = "Earliest scheduled date, inclusive (yyyy-MM-dd).")
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @Parameter(description = "Latest scheduled date, inclusive (yyyy-MM-dd).")
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @Parameter(description = "Employee id of the inspector.")
                                    @RequestParam(required = false) Long inspectorId,
                                    Pageable pageable) {
        return PageResponse.of(service.findAll(new InspectionListFilter(projectId, status, type, category, trade, tradeId,
                result, spatialNodeId, search, from, to, inspectorId), reads.inspectionsReached(), pageable));
    }

    @GetMapping("/stats")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read')")
    @Operation(
            summary = "Get inspection figures",
            description = "Headline figures for every inspection the caller can see, counted on the server over "
                    + "the same filters and project reach as the listing: total, counts by status, category and "
                    + "result, open, overdue, the pass rate and average compliance. A caller limited to some "
                    + "projects gets figures for those projects only. from and to narrow on the scheduled date; "
                    + "with both, the figures for the period of equal length just before come back as "
                    + "previousPeriod. Status and result are not filters here, since the figures break down by them."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Figures returned"),
            @ApiResponse(responseCode = "400", description = "from is after to"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections")
    })
    public InspectionStatsDto stats(@RequestParam(required = false) Long projectId,
                                    @RequestParam(required = false) InspectionType type,
                                    @RequestParam(required = false) InspectionCategory category,
                                    @RequestParam(required = false) String trade,
                                    @RequestParam(required = false) UUID tradeId,
                                    @Parameter(description = "Site structure node; counts inspections on it and on every node under it.")
                                    @RequestParam(required = false) UUID spatialNodeId,
                                    @Parameter(description = "Case-insensitive match on the inspection number, title or location.")
                                    @RequestParam(required = false) String search,
                                    @Parameter(description = "Earliest scheduled date, inclusive (yyyy-MM-dd).")
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @Parameter(description = "Latest scheduled date, inclusive (yyyy-MM-dd).")
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @Parameter(description = "Employee id of the inspector.")
                                    @RequestParam(required = false) Long inspectorId,
                                    @Parameter(description = "Only the inspections the caller is the inspector of, in place of inspectorId.")
                                    @RequestParam(defaultValue = "false") boolean mine) {
        return service.stats(new InspectionListFilter(projectId, null, type, category, trade, tradeId, null,
                spatialNodeId, search, from, to, inspectorId), reads.inspectionsReached(), mine);
    }

    @GetMapping("/summary")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read')")
    @Operation(
            summary = "List inspections as summaries",
            description = "The list endpoint for lists and cards: the same filters, search and date range "
                    + "as the full listing, each row carrying the scalar fields, the counts and the "
                    + "project and inspector by name, and no check items or defects. Read an inspection "
                    + "by id for its checklist."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of matching inspection summaries"),
            @ApiResponse(responseCode = "400", description = "from is after to"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections")
    })
    public PageResponse<InspectionSummaryDto> listSummaries(@RequestParam(required = false) Long projectId,
                                                    @RequestParam(required = false) InspectionStatus status,
                                                    @RequestParam(required = false) InspectionType type,
                                                    @RequestParam(required = false) InspectionCategory category,
                                                    @RequestParam(required = false) String trade,
                                                    @RequestParam(required = false) UUID tradeId,
                                                    @RequestParam(required = false) InspectionResult result,
                                                    @Parameter(description = "Site structure node; matches inspections on it and on every node under it.")
                                                    @RequestParam(required = false) UUID spatialNodeId,
                                                    @Parameter(description = "Case-insensitive match on the inspection number, title or location.")
                                                    @RequestParam(required = false) String search,
                                                    @Parameter(description = "Earliest scheduled date, inclusive (yyyy-MM-dd).")
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @Parameter(description = "Latest scheduled date, inclusive (yyyy-MM-dd).")
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                    @Parameter(description = "Employee id of the inspector.")
                                                    @RequestParam(required = false) Long inspectorId,
                                                    Pageable pageable) {
        return PageResponse.of(service.findSummaries(new InspectionListFilter(projectId, status, type, category, trade,
                tradeId, result, spatialNodeId, search, from, to, inspectorId), reads.inspectionsReached(), pageable));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Update an inspection",
            description = "Updates the status, result, checklist items and defects of an existing "
                    + "inspection identified by id. The checklist and defects in the payload replace "
                    + "the stored ones, so send the version the inspection was read at: a save from "
                    + "an older copy is then refused with 409 instead of erasing results recorded in "
                    + "between. The project the inspection is against is fixed when it is created and "
                    + "cannot be changed here."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Inspection updated"),
            @ApiResponse(responseCode = "400", description = "Validation failed on the request body, or the "
                    + "payload names a different project"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant"),
            @ApiResponse(responseCode = "409", description = "The payload's version is no longer current: "
                    + "someone else saved the inspection after this copy was read. The body carries "
                    + "sentVersion and currentVersion; reload the inspection and apply the change again"),
            @ApiResponse(responseCode = "422", description = "The status move submits the inspection for a "
                    + "verdict while check points are still pending. The body lists them under "
                    + "unansweredItems (index, id, category, checkPoint); answer each one, or mark it "
                    + "not-done with a remark, and submit again. Also 422 when a passed or failed "
                    + "check point marked photosRequired carries no photo: the body lists them under "
                    + "missingPhotoItems (index, id, category, checkPoint); add a photo to each and "
                    + "submit again")
    })
    public InspectionDto update(@PathVariable UUID id,
                                @Valid @RequestBody UpdateInspectionRequest req) {
        return service.update(id, req);
    }

    @PatchMapping("/{id}/check-items/{itemId}")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Record one check point",
            description = "Sets the result, remarks and measurement of a single check point and leaves "
                    + "every other check point as stored, so two inspectors working through different "
                    + "check points of the same inspection do not overwrite each other. Null fields "
                    + "keep their stored value. Allowed while the inspection is suggested, scheduled or "
                    + "in progress. Returns the whole inspection with its new version and counts. "
                    + "Check point ids change when a full PUT rebuilds the checklist, so a 404 on the "
                    + "check point means the client should reload the inspection."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Check point recorded"),
            @ApiResponse(responseCode = "400", description = "Validation failed, the inspection is no longer "
                    + "open, the status is pending, or not-done has no remark"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection in the current tenant, or the "
                    + "check point is not on it"),
            @ApiResponse(responseCode = "409", description = "A version was sent and is no longer current")
    })
    public InspectionDto recordCheckItem(@PathVariable UUID id,
                                         @PathVariable UUID itemId,
                                         @Valid @RequestBody RecordCheckItemRequest req) {
        return service.recordCheckItem(id, itemId, req);
    }

    // Photos on check points and defects (#1156). Presign once for the inspection, PUT each file to
    // its URL, then add the returned keys to the check point or defect they show. The keys are
    // stored in that entry's photos list, which a full PUT carries through by value, so a photo
    // survives the checklist being rebuilt as long as the client sends photos back unchanged.

    @PostMapping("/{id}/photos/presign")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Presign photo uploads for check points and defects",
            description = "Step one of adding photos: for each declared image, returns a storage key and a "
                    + "short-lived URL to PUT the file to, sending the same Content-Type. Nothing is "
                    + "recorded yet. Step two names the keys on POST .../check-items/{itemId}/photos or "
                    + ".../defects/{defectId}/photos. Up to 20 images per call; only image/* types."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Upload URLs returned"),
            @ApiResponse(responseCode = "400", description = "Nothing declared, too many, a missing filename, or not an image"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public List<PresignedUpload> presignPhotos(@PathVariable UUID id, @RequestBody List<UploadRequest> uploads) {
        return service.presignPhotos(id, uploads);
    }

    @PostMapping("/{id}/check-items/{itemId}/photos")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Add uploaded photos to a check point",
            description = "Step two: appends the uploaded photos to the check point's photos list, after "
                    + "checking each key was issued for this inspection and the file is in storage. Allowed "
                    + "while the inspection is suggested, scheduled or in progress. Returns the whole "
                    + "inspection, where photoUrls on the check point gives a display URL for each photo."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Photos added"),
            @ApiResponse(responseCode = "400", description = "The inspection is not open, a key was not issued "
                    + "for this inspection, or its upload did not complete"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection, or the check point is not on it"),
            @ApiResponse(responseCode = "409", description = "A version was sent and is no longer current")
    })
    public InspectionDto addCheckItemPhotos(@PathVariable UUID id, @PathVariable UUID itemId,
                                            @Valid @RequestBody InspectionPhotosRequest req) {
        return service.addCheckItemPhotos(id, itemId, req);
    }

    @DeleteMapping("/{id}/check-items/{itemId}/photos")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Remove a photo from a check point",
            description = "Removes the photo with the given key from the check point while the inspection is open."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Photo removed"),
            @ApiResponse(responseCode = "400", description = "The inspection is not open"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection, check point or photo"),
            @ApiResponse(responseCode = "409", description = "A version was sent and is no longer current")
    })
    public InspectionDto removeCheckItemPhoto(@PathVariable UUID id, @PathVariable UUID itemId,
                                              @RequestParam String key,
                                              @RequestParam(required = false) Long version) {
        return service.removeCheckItemPhoto(id, itemId, key, version);
    }

    @PostMapping("/{id}/defects/{defectId}/photos")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Add uploaded photos to a defect",
            description = "Step two for a defect: as for a check point, but allowed at any status except "
                    + "cancelled, since corrective work is photographed after the inspection is concluded."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Photos added"),
            @ApiResponse(responseCode = "400", description = "The inspection is cancelled, a key was not issued "
                    + "for this inspection, or its upload did not complete"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection, or the defect is not on it"),
            @ApiResponse(responseCode = "409", description = "A version was sent and is no longer current")
    })
    public InspectionDto addDefectPhotos(@PathVariable UUID id, @PathVariable UUID defectId,
                                         @Valid @RequestBody InspectionPhotosRequest req) {
        return service.addDefectPhotos(id, defectId, req);
    }

    @DeleteMapping("/{id}/defects/{defectId}/photos")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Remove a photo from a defect",
            description = "Removes the photo with the given key from the defect, with any marks drawn on it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Photo removed"),
            @ApiResponse(responseCode = "400", description = "The inspection is cancelled"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection, defect or photo"),
            @ApiResponse(responseCode = "409", description = "A version was sent and is no longer current")
    })
    public InspectionDto removeDefectPhoto(@PathVariable UUID id, @PathVariable UUID defectId,
                                           @RequestParam String key,
                                           @RequestParam(required = false) Long version) {
        return service.removeDefectPhoto(id, defectId, key, version);
    }

    @GetMapping("/{id}/annotations")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read') and @inspectionReads.mayReadInspection(#id)")
    @Operation(
            summary = "List the marks drawn over an inspection's defect photos",
            description = "Returns a page of annotations. Each one names the photo it is drawn on, "
                    + "exactly as that photo appears in a defect's photos list, and positions itself "
                    + "as fractions of the image so it holds its place at any rendered size."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of annotations"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public PageResponse<DefectPhotoAnnotationDto> listAnnotations(@PathVariable UUID id, Pageable pageable) {
        return PageResponse.of(annotationService.findByInspection(id, pageable));
    }

    @PutMapping("/{id}/annotations")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Replace the marks drawn over an inspection's defect photos",
            description = "Stores the supplied set and discards whatever was there before, so one "
                    + "save records the whole mark-up canvas. Every mark must name a photo that one "
                    + "of the inspection's defects actually carries. Marks do not survive the photo "
                    + "they are drawn on being replaced: the coordinates describe a region of that "
                    + "image, so on a different one they would be evidence pointing at nothing."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Annotations stored"),
            @ApiResponse(responseCode = "400", description = "Validation failed, or a mark names a photo "
                    + "no defect on this inspection carries"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public List<DefectPhotoAnnotationDto> replaceAnnotations(
            @PathVariable UUID id,
            @Valid @RequestBody ReplaceAnnotationsRequest req) {
        return annotationService.replaceForInspection(id, req);
    }

    @GetMapping("/{id}/pdf")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read') and @inspectionReads.mayReadInspection(#id)")
    @Operation(
            summary = "Download the QA/QC inspection report",
            description = "Renders the inspection into a PDF: its check points with the acceptance "
                    + "criterion, tolerance, measurement and computed deviation for each, its defects, "
                    + "the summary counts, and the annotated photographs of those defects. The check "
                    + "point and defect tables print at most 500 rows each; the report states the true "
                    + "totals and flags itself when it is showing only part of them."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "PDF generated and returned as an attachment"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant"),
            @ApiResponse(responseCode = "500", description = "PDF rendering failed")
    })
    public ResponseEntity<byte[]> downloadReport(@PathVariable UUID id) throws IOException {
        RenderedReport report = reportService.render(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + report.documentName() + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(report.content());
    }

    // Evidence: the paperwork an inspection rests on, filed against the inspection itself.
    //
    // These sit here rather than on the generic attachment controller because that one keys on a
    // numeric entity id and an inspection is keyed by UUID, and because the removal rule below is
    // an inspection rule, not an attachment rule. Uploading is the same two shapes as everywhere
    // else: straight through the API for a scanned certificate, presign then register for a large
    // file that should not pass through the API or the CDN in front of it.
    //
    // What kind of document a file is, when it was issued and when it lapses are recorded
    // afterwards through PATCH /api/v1/attachment/web/attachmentId/{attachmentId}/document, which
    // already serves every module and needed nothing added for this one.

    @GetMapping("/{id}/evidence")
    @PreAuthorize("@access.canOnAnyProject('inspections', 'read') and @inspectionReads.mayReadInspection(#id)")
    @Operation(
            summary = "List an inspection's evidence",
            description = "Returns the files filed against the inspection: the permit, certificate "
                    + "or approval a compliance inspection stands in for, test reports, and any other "
                    + "supporting document, each with a time-limited download URL and, where one was "
                    + "recorded, its document type and expiry. An AI-suggested inspection is a "
                    + "recommendation and its evidence list being empty is the normal state; a "
                    + "suggestion is not itself proof of compliance."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Evidence returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public List<AttachmentDto> readEvidence(@PathVariable UUID id) {
        return evidenceService.list(id);
    }

    @PostMapping(value = "/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('inspections', 'create')")
    @Operation(
            summary = "Attach evidence to an inspection",
            description = "Uploads one or more files straight through the API and files them against "
                    + "the inspection. Accepted at any point in the inspection's life, including after "
                    + "it has passed: a certificate routinely arrives after the work was signed off, "
                    + "and that is exactly the record this exists to hold."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Evidence attached"),
            @ApiResponse(responseCode = "400", description = "No files were sent, or one is already attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public ResponseEntity<List<AttachmentDto>> attachEvidence(
            @PathVariable UUID id,
            @RequestParam("attachments") List<MultipartFile> attachments) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evidenceService.upload(id, attachments));
    }

    @PostMapping("/{id}/evidence/presign")
    @PreAuthorize("@access.can('inspections', 'create')")
    @Operation(
            summary = "Presign evidence uploads",
            description = "Step one of the direct-to-storage path: for each declared file, returns a "
                    + "short-lived URL the client PUTs it to, bypassing the API and the CDN in front "
                    + "of it. Site photographs and scanned approvals routinely exceed what the "
                    + "streaming path allows."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Presigned upload URLs returned"),
            @ApiResponse(responseCode = "400", description = "A file was declared twice, or is already attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public List<PresignedUpload> presignEvidence(
            @PathVariable UUID id,
            @RequestBody List<UploadRequest> uploads) {
        return evidenceService.presign(id, uploads);
    }

    @PostMapping("/{id}/evidence/register")
    @PreAuthorize("@access.can('inspections', 'create')")
    @Operation(
            summary = "Register presigned evidence uploads",
            description = "Step two of the direct-to-storage path: confirms the storage keys once "
                    + "each object is verified present in storage, so a caller cannot record evidence "
                    + "for a file that was never uploaded."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Evidence registered"),
            @ApiResponse(responseCode = "400", description = "A referenced object is missing from storage"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No inspection with the given id in the current tenant")
    })
    public ResponseEntity<List<AttachmentDto>> registerEvidence(
            @PathVariable UUID id,
            @RequestBody List<RegisterUploadRequest> uploads) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evidenceService.register(id, uploads));
    }

    @DeleteMapping("/{id}/evidence/{attachmentId}")
    @PreAuthorize("@access.can('inspections', 'edit')")
    @Operation(
            summary = "Remove evidence from an inspection",
            description = "Deletes one file and its stored object. Refused once the inspection has "
                    + "reached a verdict, that is once it is passed, passed with remarks or failed: "
                    + "those files were part of the record when somebody reached that conclusion. A "
                    + "file that turns out to be wrong is superseded by uploading the correct one."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Evidence removed"),
            @ApiResponse(responseCode = "400", description = "The inspection has been judged and its evidence is frozen"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to inspections"),
            @ApiResponse(responseCode = "404", description = "No such inspection, or the file is not filed against it"),
            @ApiResponse(responseCode = "409", description = "An observation region is drawn on the file")
    })
    public ResponseEntity<Void> removeEvidence(@PathVariable UUID id, @PathVariable Long attachmentId) {
        evidenceService.delete(id, attachmentId);
        return ResponseEntity.noContent().build();
    }
}
