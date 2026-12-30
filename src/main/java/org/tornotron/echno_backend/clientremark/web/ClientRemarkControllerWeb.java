package org.tornotron.echno_backend.clientremark.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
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
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;
import org.tornotron.echno_backend.clientremark.dto.ClientRemarkDto;
import org.tornotron.echno_backend.clientremark.dto.CreateClientRemarkRequest;
import org.tornotron.echno_backend.clientremark.dto.ResolveClientRemarkRequest;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkService;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;

@RestController
@Validated
@RequestMapping("/api/v1/client-remarks/web")
@Tag(
        name = "Client Remarks",
        description = "Remarks a client or owner leaves on a task, inspection or bill they can see. A remark goes to "
                + "the person responsible for the item: a task's assignee or else a project manager, an inspection's "
                + "inspector or else a project manager, a bill's preparer or submitter or else a finance manager. "
                + "Leaving one needs client-remarks:create on the item's project and a read of the item. While a "
                + "remark is open, and the organization's client-remarks setting is on (the default), staff writes "
                + "to the item are refused with 409 CLIENT_REMARK_OPEN. Resolving needs client-remarks:resolve on the "
                + "project and a note, and the caller must be the person the remark went to or someone who may "
                + "change the item. Lists are newest first."
)
public class ClientRemarkControllerWeb {

    private final ClientRemarkService service;

    public ClientRemarkControllerWeb(ClientRemarkService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("@access.canOnAnyProject('client-remarks', 'create')")
    @Operation(
            summary = "Leave a client remark on an item",
            description = "Records the remark on the named task, inspection or bill and notifies the person "
                    + "responsible for it. The author is taken from the session and needs client-remarks:create on "
                    + "the item's project; an item the caller cannot read is reported missing."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Remark recorded"),
            @ApiResponse(responseCode = "400", description = "A field failed validation"),
            @ApiResponse(responseCode = "403", description = "Caller may not leave remarks on the item's project"),
            @ApiResponse(responseCode = "404", description = "No such item that the caller can see")
    })
    public ResponseEntity<ClientRemarkDto> createRemark(@Valid @RequestBody CreateClientRemarkRequest request) {
        return new ResponseEntity<>(service.create(request), HttpStatus.CREATED);
    }

    @GetMapping("/items/{itemType}/{itemId}")
    @PreAuthorize("@access.canOnAnyProject('client-remarks', 'read') or @access.canOnAnyProject('client-remarks', 'create')")
    @Operation(
            summary = "List an item's client remarks, paginated",
            description = "Returns a page of the remarks on one task, inspection or bill, newest first, optionally "
                    + "narrowed to one status. A reader on the item's project sees every remark on it; an author "
                    + "sees their own."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of remarks returned"),
            @ApiResponse(responseCode = "403", description = "Caller may neither read nor leave client remarks")
    })
    public ResponseEntity<PageResponse<ClientRemarkDto>> listItemRemarks(
            @Valid @ParameterObject PageQuery pageQuery,
            @Parameter(description = "The kind of item: TASK, INSPECTION or BILL.") @PathVariable
            ClientRemarkItemType itemType,
            @PathVariable String itemId,
            @Parameter(description = "Only remarks with this status.")
            @RequestParam(required = false) ClientRemarkStatus status) {
        return ResponseEntity.ok(PageResponse.of(service.listForItem(itemType, itemId, status,
                pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/projects/{projectId}")
    @PreAuthorize("@access.canOn(#projectId, 'client-remarks', 'read') or @access.canOn(#projectId, 'client-remarks', 'create')")
    @Operation(
            summary = "List a project's client remarks, paginated",
            description = "Returns a page of the remarks on the project's items, newest first, optionally narrowed "
                    + "to one status and to those routed to the caller. A reader on the project sees every remark; "
                    + "an author sees their own."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of remarks returned"),
            @ApiResponse(responseCode = "403", description = "Caller may neither read nor leave client remarks on the project")
    })
    public ResponseEntity<PageResponse<ClientRemarkDto>> listProjectRemarks(
            @Valid @ParameterObject PageQuery pageQuery,
            @PathVariable Long projectId,
            @Parameter(description = "Only remarks with this status.")
            @RequestParam(required = false) ClientRemarkStatus status,
            @Parameter(description = "Only remarks routed to the caller.")
            @RequestParam(defaultValue = "false") boolean routedToMe) {
        return ResponseEntity.ok(PageResponse.of(service.listForProject(projectId, status, routedToMe,
                pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.canOnAnyProject('client-remarks', 'read') or @access.canOnAnyProject('client-remarks', 'create')")
    @Operation(summary = "Get a client remark by id",
            description = "Returns the remark if the caller wrote it or reads remarks on its project.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Remark found"),
            @ApiResponse(responseCode = "403", description = "Caller may neither read nor leave client remarks"),
            @ApiResponse(responseCode = "404", description = "No remark with the given id that the caller may read")
    })
    public ResponseEntity<ClientRemarkDto> getRemark(@PathVariable UUID id) {
        return ResponseEntity.ok(service.get(id));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("@access.canOnAnyProject('client-remarks', 'resolve')")
    @Operation(
            summary = "Resolve a client remark",
            description = "Closes an open remark with a note on how it was addressed, which lifts its hold on the "
                    + "item, and tells the author. The caller needs client-remarks:resolve on the project and must be "
                    + "the person the remark went to or someone who may change the item."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Remark resolved"),
            @ApiResponse(responseCode = "400", description = "The remark is already resolved, or the note is missing"),
            @ApiResponse(responseCode = "403", description = "Caller may not resolve this remark"),
            @ApiResponse(responseCode = "404", description = "No remark with the given id that the caller may read")
    })
    public ResponseEntity<ClientRemarkDto> resolveRemark(@PathVariable UUID id,
                                                         @Valid @RequestBody ResolveClientRemarkRequest request) {
        return ResponseEntity.ok(service.resolve(id, request.note()));
    }
}
