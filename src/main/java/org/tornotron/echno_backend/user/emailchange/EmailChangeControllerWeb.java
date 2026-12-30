package org.tornotron.echno_backend.user.emailchange;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.user.emailchange.dto.EmailChangeRejectionDto;
import org.tornotron.echno_backend.user.emailchange.dto.EmailChangeRequestCreationDto;
import org.tornotron.echno_backend.user.emailchange.dto.EmailChangeRequestDto;

import java.util.List;
import java.util.UUID;

/**
 * Changing the address a person signs in with. Any member asks for their own change; deciding asks
 * for the team area's named {@code manage-user-accounts} action across the organization, which the
 * System Admin alone holds from the starting grants. The System Admin is the role that administers one
 * organization, the Organisation Admin of the product owner's decision of 30 Dec 2026 that only that
 * administrator changes a person's email address. Platform staff have no path here: no
 * {@code platform-admin} check admits them, and every request is read within the caller's organization.
 * The address on the employee record answers to the same action ({@code EmployeePatchFieldScope}).
 */
@RestController
@RequestMapping("/api/v1/email-change-requests/web")
@Validated
@Tag(name = "Email change requests",
        description = "A person asks to sign in with a different address and a System Admin approves or rejects "
                + "it. On approval the identity provider is changed first and Echno's record follows.")
public class EmailChangeControllerWeb {

    static final String MEMBER = "@access.isMember()";
    static final String ADMIN = "@access.can('team', 'manage-user-accounts') "
            + "and @teamAccess.acrossOrganization('manage-user-accounts')";

    private final EmailChangeService emailChanges;

    public EmailChangeControllerWeb(EmailChangeService emailChanges) {
        this.emailChanges = emailChanges;
    }

    @PostMapping
    @PreAuthorize(MEMBER)
    @Operation(summary = "Ask to change my sign-in email",
            description = "Records the request and tells the organization's System Admins. Nothing changes until "
                    + "one of them approves it.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Request recorded"),
            @ApiResponse(responseCode = "400", description = "Not an address, or already the caller's own"),
            @ApiResponse(responseCode = "409", description = "Another account uses the address, or the caller has a "
                    + "request still open")
    })
    public ResponseEntity<EmailChangeRequestDto> request(@Valid @RequestBody EmailChangeRequestCreationDto request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(emailChanges.request(request.newEmail()));
    }

    @GetMapping("/mine")
    @PreAuthorize(MEMBER)
    @Operation(summary = "My email change requests", description = "The caller's requests here, newest first.")
    public ResponseEntity<List<EmailChangeRequestDto>> mine() {
        return ResponseEntity.ok(emailChanges.mine());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(MEMBER)
    @Operation(summary = "Cancel my email change request", description = "Only while it waits for a decision.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request cancelled"),
            @ApiResponse(responseCode = "400", description = "Already decided"),
            @ApiResponse(responseCode = "404", description = "No such request of the caller's here")
    })
    public ResponseEntity<EmailChangeRequestDto> cancel(@PathVariable UUID id) {
        return ResponseEntity.ok(emailChanges.cancel(id));
    }

    @GetMapping
    @PreAuthorize(ADMIN)
    @Operation(summary = "List email change requests",
            description = "The organization's requests, newest first, optionally of one status.")
    public ResponseEntity<List<EmailChangeRequestDto>> list(
            @Parameter(description = "Only requests in this status.") @RequestParam(required = false)
            EmailChangeStatus status,
            @Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(emailChanges.list(status, pageQuery));
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Approve an email change",
            description = "The identity provider is changed once this commits, then Echno's record. The request "
                    + "reads APPROVED until then and APPLIED after.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Approved"),
            @ApiResponse(responseCode = "400", description = "Already decided"),
            @ApiResponse(responseCode = "404", description = "No such request in this organization"),
            @ApiResponse(responseCode = "409", description = "Another account now uses the address")
    })
    public ResponseEntity<EmailChangeRequestDto> approve(@PathVariable UUID id) {
        return ResponseEntity.ok(emailChanges.approve(id));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Reject an email change", description = "The person is told, with the reason if one is given.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Rejected"),
            @ApiResponse(responseCode = "400", description = "Already decided"),
            @ApiResponse(responseCode = "404", description = "No such request in this organization")
    })
    public ResponseEntity<EmailChangeRequestDto> reject(@PathVariable UUID id,
                                                        @Valid @RequestBody(required = false) EmailChangeRejectionDto body) {
        return ResponseEntity.ok(emailChanges.reject(id, body == null ? null : body.reason()));
    }
}
