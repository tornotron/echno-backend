package org.tornotron.echno_backend.invitation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationImportDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationPreviewDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRequestDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationResultDto;

/**
 * Invitations for a list of people uploaded as a sheet. The same guard as a single invitation: the team
 * area's named {@code invite} action across the organization.
 */
@RestController
@RequestMapping("/api/v1/invitations/web/bulk")
@Validated
@Tag(name = "Invitations",
        description = "Invitations by link to join the caller's organization, with the roles the person gets "
                + "and the employee details the join form collects. The identity provider sends the email. "
                + "Nobody becomes an employee until they accept with the invited address.")
public class BulkInvitationControllerWeb {

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final BulkInvitationService bulk;

    public BulkInvitationControllerWeb(BulkInvitationService bulk) {
        this.bulk = bulk;
    }

    @GetMapping("/template")
    @PreAuthorize(InvitationControllerWeb.GUARD)
    @Operation(summary = "Download the bulk invitation template",
            description = "An empty .xlsx with the header row Name, Email, Designation, Phone. Name and Email are "
                    + "required in each row; Designation and Phone may be left blank.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The template, as an attachment"),
            @ApiResponse(responseCode = "403", description = "Caller may not invite")
    })
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"employee-invitations.xlsx\"")
                .contentType(MediaType.parseMediaType(XLSX))
                .body(InvitationSheet.template());
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(InvitationControllerWeb.GUARD)
    @Operation(summary = "Preview a list of people to invite",
            description = "Reads an .xlsx or .csv (field file, at most 2 MB and 500 people) with the columns Name, "
                    + "Email, Designation and Phone, and answers row by row whether the person can be invited: a "
                    + "missing name or email, an address that is not one, an address listed twice, a designation "
                    + "or phone in the wrong form, or a person who is already an employee here or already has an "
                    + "open invitation. Writes nothing. A file that cannot be used at all, such as one with no "
                    + "header row or more than 500 people, is answered with fileErrors and no rows.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The file was read; problems in it are in the body"),
            @ApiResponse(responseCode = "400", description = "No file, or a file larger than 2 MB"),
            @ApiResponse(responseCode = "403", description = "Caller may not invite")
    })
    public ResponseEntity<BulkInvitationPreviewDto> preview(@RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(bulk.preview(file));
    }

    @PostMapping
    @PreAuthorize(InvitationControllerWeb.GUARD)
    @Operation(summary = "Invite a list of people",
            description = "Takes the rows the preview returned, with one role and one reporting manager for all of "
                    + "them, checks each row again by the preview's rules, and invites the ready ones exactly as a "
                    + "single invitation would: the identity provider sends each person a link, and nobody becomes "
                    + "an employee until they accept. Each row is recorded on its own, so a row that fails does "
                    + "not stop the rest. Repeating the request sends nothing twice: rows already sent come back "
                    + "as ALREADY_INVITED. Each request adds one entry to the import history, with the fileName "
                    + "sent and the counts.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Each row's outcome, in the order given"),
            @ApiResponse(responseCode = "400", description = "No rows, more than 500, a fileName over 255 characters, or "
                    + "no reporting manager where one is needed"),
            @ApiResponse(responseCode = "403", description = "Caller may not invite, or may not give the role"),
            @ApiResponse(responseCode = "404", description = "The role is not in this organization")
    })
    public ResponseEntity<BulkInvitationResultDto> invite(@Valid @RequestBody BulkInvitationRequestDto request) {
        return ResponseEntity.ok(bulk.invite(request));
    }

    @GetMapping("/imports")
    @PreAuthorize(InvitationControllerWeb.GUARD)
    @Operation(summary = "List the organization's bulk invitation imports",
            description = "One entry per confirmed list in the caller's organization, newest first: when it was sent, "
                    + "by whom, from which file, and how many rows were sent, failed and skipped.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One page of imports"),
            @ApiResponse(responseCode = "403", description = "Caller may not invite")
    })
    public ResponseEntity<PageResponse<BulkInvitationImportDto>> imports(@Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(PageResponse.of(bulk.imports(pageQuery)));
    }
}
