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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.NcrStatus;
import org.tornotron.echno_backend.modules.inspections.NcrType;
import org.tornotron.echno_backend.modules.inspections.dtos.AssignNcrRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateNcrRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrDto;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrStatsDto;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrStatsFilter;
import org.tornotron.echno_backend.modules.inspections.dtos.NcrRemarksRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.VerifyNcrRequest;
import org.tornotron.echno_backend.modules.inspections.pdf.NcrReportPdfService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionReads;
import org.tornotron.echno_backend.modules.inspections.service.NcrService;
import org.tornotron.echno_backend.pdfGeneration.RenderedReport;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequireSubscription(feature = InspectionsModule.FEATURE_KEY)
@RequestMapping("/api/v1/ncrs/web")
@RequiredArgsConstructor
@Tag(
        name = "Non-conformance reports",
        description = "The accountability trail over work that failed an inspection: who raised the "
                + "non-conformance, which site engineer owns it, who re-inspected it and who closed "
                + "it. The lifecycle runs open, assigned, corrective action complete, verified, "
                + "closed, with reject and reopen as the ways off that line; a step that is not part "
                + "of it is refused rather than recorded. All endpoints are tenant scoped, and the "
                + "authority is split along the same line as the lifecycle: the QA engineer and the "
                + "safety officer raise and assign, the site engineer reports the corrective work "
                + "done, and verifying, rejecting, reopening and closing need the sign-off role for "
                + "that report's own discipline, so a safety officer cannot close a quality report or "
                + "the other way round."
)
public class NcrControllerWeb {

    private final NcrService service;
    private final NcrReportPdfService reportService;
    private final InspectionReads reads;

    @PostMapping
    @PreAuthorize("@access.can('ncrs', 'create')")
    @Operation(
            summary = "Raise a non-conformance report",
            description = "Raises an NCR against an inspection, and against one of its defects when "
                    + "one is named. The NCR number, the type (from the inspection's category) and "
                    + "the raiser are all set server-side. Naming a site engineer assigns it in the "
                    + "same step."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "NCR raised"),
            @ApiResponse(responseCode = "400", description = "Validation failed on the request body"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No such inspection in the current tenant, or the "
                    + "named defect does not belong to it")
    })
    public ResponseEntity<NcrDto> create(@Valid @RequestBody CreateNcrRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(req));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.canOnAnyProject('ncrs', 'read') and @inspectionReads.mayReadNcr(#id)")
    @Operation(summary = "Get a non-conformance report by id",
            description = "Returns the report of the caller's organization.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto get(@PathVariable UUID id) {
        return service.findById(id);
    }

    @GetMapping
    @PreAuthorize("@access.canOnAnyProject('ncrs', 'read')")
    @Operation(
            summary = "List non-conformance reports",
            description = "Returns a page of NCRs in the current tenant. Every parameter is an "
                    + "optional filter, and they narrow together. projectId matches every report "
                    + "whose inspection belongs to that project, which is also the project each "
                    + "row reports. Setting open=true returns the "
                    + "punch list: every NCR that has not been closed, whatever stage it has "
                    + "reached. siteEngineerId, raisedById, verifiedById and closedById are "
                    + "employee ids, the same ids the employee directory hands out, and they "
                    + "answer a person's trail through the register: what they were given, what "
                    + "they raised, what they accepted on re-inspection and what they closed. "
                    + "search matches the NCR number or title. Each row names the project and the "
                    + "four people next to their ids."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of matching NCRs"),
            @ApiResponse(responseCode = "403", description = "Caller may not read NCRs")
    })
    public PageResponse<NcrDto> list(@RequestParam(required = false) Long projectId,
                             @RequestParam(required = false) UUID inspectionId,
                             @RequestParam(required = false) NcrType type,
                             @RequestParam(required = false) NcrStatus status,
                             @RequestParam(required = false) Long siteEngineerId,
                             @RequestParam(required = false) Long raisedById,
                             @RequestParam(required = false) Long verifiedById,
                             @RequestParam(required = false) Long closedById,
                             @RequestParam(required = false) Boolean open,
                             @Parameter(description = "Case-insensitive match on the NCR number or title.")
                             @RequestParam(required = false) String search,
                             Pageable pageable) {
        return PageResponse.of(service.findAll(projectId, inspectionId, type, status, siteEngineerId,
                raisedById, verifiedById, closedById, open, search, reads.ncrsReached(), pageable));
    }

    @GetMapping("/stats")
    @PreAuthorize("@access.canOnAnyProject('ncrs', 'read')")
    @Operation(
            summary = "Get NCR figures",
            description = "Headline figures for every NCR the caller can see, counted on the server over the same "
                    + "filters and project reach as the register: total, open (not closed), awaiting action "
                    + "(neither verified nor closed), overdue, counts by status and severity, and the average days "
                    + "to close. A caller limited to some projects gets figures for those projects only. category "
                    + "is the category of the inspection each report was raised against. from and to narrow on the "
                    + "date a report was raised; with both, the figures for the period of equal length just before "
                    + "come back as previousPeriod. Status and open are not filters here, since the figures break "
                    + "down by them."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Figures returned"),
            @ApiResponse(responseCode = "400", description = "from is after to"),
            @ApiResponse(responseCode = "403", description = "Caller may not read NCRs")
    })
    public NcrStatsDto stats(@RequestParam(required = false) Long projectId,
                             @RequestParam(required = false) UUID inspectionId,
                             @RequestParam(required = false) NcrType type,
                             @Parameter(description = "Category of the inspection each report was raised against.")
                             @RequestParam(required = false) InspectionCategory category,
                             @RequestParam(required = false) Long siteEngineerId,
                             @RequestParam(required = false) Long raisedById,
                             @RequestParam(required = false) Long verifiedById,
                             @RequestParam(required = false) Long closedById,
                             @Parameter(description = "Case-insensitive match on the NCR number or title.")
                             @RequestParam(required = false) String search,
                             @Parameter(description = "Earliest raised date, inclusive (yyyy-MM-dd), in the sites' zone.")
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                             @Parameter(description = "Latest raised date, inclusive (yyyy-MM-dd), in the sites' zone.")
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                             @Parameter(description = "Only the reports assigned to the caller as site engineer, in place of siteEngineerId.")
                             @RequestParam(defaultValue = "false") boolean mine) {
        return service.stats(new NcrStatsFilter(projectId, inspectionId, type, category, siteEngineerId, raisedById,
                verifiedById, closedById, search, from, to), reads.ncrsReached(), mine);
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("@access.can('ncrs', 'edit')")
    @Operation(
            summary = "Assign a non-conformance report",
            description = "Hands the corrective work to a site engineer, or moves it to a different "
                    + "one. Allowed from open, rejected and reopened."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR assigned"),
            @ApiResponse(responseCode = "400", description = "The NCR is at a stage it cannot be assigned from"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto assign(@PathVariable UUID id, @Valid @RequestBody AssignNcrRequest req) {
        return service.assign(id, req);
    }

    @PostMapping("/{id}/corrective-action-complete")
    @PreAuthorize("@access.can('ncrs', 'report-corrective-action')")
    @Operation(
            summary = "Report the corrective action complete",
            description = "The site engineer reports the work done and the NCR ready for "
                    + "re-inspection. This is as far as the assignee takes it: accepting the work "
                    + "and closing the report are separate steps."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Corrective action recorded"),
            @ApiResponse(responseCode = "400", description = "The NCR is not assigned, so there is no work to report"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto markCorrectiveActionComplete(@PathVariable UUID id,
                                               @Valid @RequestBody(required = false) NcrRemarksRequest req) {
        return service.markCorrectiveActionComplete(id, remarksOf(req));
    }

    @PostMapping("/{id}/verify")
    @PreAuthorize("@inspectionSecurity.maySignOffNcr(#id, @access.can('ncrs', 'sign-off-quality'), @access.can('ncrs', 'sign-off-safety'))")
    @Operation(
            summary = "Verify the corrective action",
            description = "Records that the corrective work was re-inspected and accepted. Naming a "
                    + "passed reinspection ties the verification to it and takes the verifier and "
                    + "time from its outcome; without one, the verification stands on the caller."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR verified"),
            @ApiResponse(responseCode = "400", description = "The corrective action has not been reported "
                    + "complete, or the named reinspection is not this NCR's or has not passed"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto verify(@PathVariable UUID id,
                         @Valid @RequestBody(required = false) VerifyNcrRequest req) {
        return service.verify(id, req == null ? null : req.remarks(), req == null ? null : req.reinspectionId());
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("@inspectionSecurity.maySignOffNcr(#id, @access.can('ncrs', 'sign-off-quality'), @access.can('ncrs', 'sign-off-safety'))")
    @Operation(
            summary = "Reject the corrective action",
            description = "Records that the corrective work was re-inspected and not accepted. The "
                    + "NCR goes back to the site engineer."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR rejected"),
            @ApiResponse(responseCode = "400", description = "The corrective action has not been reported complete"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto reject(@PathVariable UUID id,
                         @Valid @RequestBody(required = false) NcrRemarksRequest req) {
        return service.reject(id, remarksOf(req));
    }

    @PostMapping("/{id}/reopen")
    @PreAuthorize("@inspectionSecurity.maySignOffNcr(#id, @access.can('ncrs', 'sign-off-quality'), @access.can('ncrs', 'sign-off-safety'))")
    @Operation(
            summary = "Reopen a non-conformance report",
            description = "Records that the same non-conformance has come back after it was verified "
                    + "or closed. It is recorded on the original report, because that report's "
                    + "history is the evidence that it recurred."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR reopened"),
            @ApiResponse(responseCode = "400", description = "The NCR has not been verified or closed"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto reopen(@PathVariable UUID id,
                         @Valid @RequestBody(required = false) NcrRemarksRequest req) {
        return service.reopen(id, remarksOf(req));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("@inspectionSecurity.maySignOffNcr(#id, @access.can('ncrs', 'sign-off-quality'), @access.can('ncrs', 'sign-off-safety'))")
    @Operation(
            summary = "Close a non-conformance report",
            description = "Closes a verified NCR and records who closed it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NCR closed"),
            @ApiResponse(responseCode = "400", description = "The NCR has not been verified"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant")
    })
    public NcrDto close(@PathVariable UUID id) {
        return service.close(id);
    }

    /** The remark, when a body was sent at all. Every note on the lifecycle is optional. */
    private static String remarksOf(NcrRemarksRequest req) {
        return req == null ? null : req.remarks();
    }

    /*
     * Mapped ahead of /{id}/pdf on purpose. Spring's path-pattern comparator sorts a
     * literal segment before a template variable, so /punch-list/pdf wins the match and
     * "punch-list" is never offered to the UUID converter.
     */
    @GetMapping("/punch-list/pdf")
    @PreAuthorize("@access.canOnAnyProject('ncrs', 'read')")
    @Operation(
            summary = "Download the punch list",
            description = "Renders every non-conformance that is not yet closed, newest first. This "
                    + "is the same query the open=true filter on the listing answers, rendered rather "
                    + "than recomputed. The projectId, inspectionId, type and siteEngineerId "
                    + "parameters narrow it the same way they narrow the listing, and so does the caller's project "
                    + "reach: a reader limited to some projects gets theirs only. At most 500 rows print; the document "
                    + "states the true total and flags itself when it is showing only part of it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "PDF generated and returned as an attachment"),
            @ApiResponse(responseCode = "403", description = "Caller may not read NCRs"),
            @ApiResponse(responseCode = "500", description = "PDF rendering failed")
    })
    public ResponseEntity<byte[]> downloadPunchList(
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false) UUID inspectionId,
            @RequestParam(required = false) NcrType type,
            @RequestParam(required = false) Long siteEngineerId) throws IOException {
        return asAttachment(reportService.renderPunchList(projectId, inspectionId, type, siteEngineerId,
                reads.ncrsReached()));
    }

    @GetMapping("/{id}/pdf")
    @PreAuthorize("@access.canOnAnyProject('ncrs', 'read') and @inspectionReads.mayReadNcr(#id)")
    @Operation(
            summary = "Download a non-conformance report",
            description = "Renders one report with its full accountability trail: who raised it and "
                    + "when, which site engineer owns it, the corrective action they reported and the "
                    + "date they reported it, who accepted it and when, and who closed it and when. A "
                    + "stage that has not happened prints as blank rather than being hidden, so a "
                    + "reader can see how far the report got."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "PDF generated and returned as an attachment"),
            @ApiResponse(responseCode = "403", description = "Caller may not read NCRs"),
            @ApiResponse(responseCode = "404", description = "No NCR with the given id in the current tenant"),
            @ApiResponse(responseCode = "500", description = "PDF rendering failed")
    })
    public ResponseEntity<byte[]> downloadReport(@PathVariable UUID id) throws IOException {
        return asAttachment(reportService.render(id));
    }

    private static ResponseEntity<byte[]> asAttachment(RenderedReport report) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + report.documentName() + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(report.content());
    }
}
