package org.tornotron.echno_backend.organization;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tornotron.echno_backend.organization.dto.DatasetConsentDto;
import org.tornotron.echno_backend.organization.dto.DatasetConsentUpdateDto;
import org.tornotron.echno_backend.organization.dto.DocumentNumberingDto;
import org.tornotron.echno_backend.organization.dto.DocumentNumberingUpdateDto;
import org.tornotron.echno_backend.organization.dto.ClientRemarksSettingDto;
import org.tornotron.echno_backend.organization.dto.ClientRemarksSettingUpdateDto;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationSimpleDto;

import java.util.List;
import java.util.Map;
import org.tornotron.echno_backend.organization.dto.OrganizationUpdateFieldsDto;

@RestController
@RequestMapping("/api/v1/organization/web")
@Validated
@Tag(
        name = "Organizations",
        description = "Tenant-scoped organization access for the current user: creating an organization, "
                + "listing and reading the organizations the caller is a member of, and updating or "
                + "deleting an organization the caller administers. Companies such as Riverside Builders are "
                + "represented as an organization."
)
public class OrganizationWebController {

    private final OrganizationService service;
    private final JsonPartBinder jsonPartBinder;
    private final DocumentNumberingSettingsService documentNumbering;

    public OrganizationWebController(OrganizationService service, JsonPartBinder jsonPartBinder,
                                     DocumentNumberingSettingsService documentNumbering) {
        this.jsonPartBinder = jsonPartBinder;
        this.service = service;
        this.documentNumbering = documentNumbering;
    }
    /**
     * Creates a new organization.
     *
     * <p>This is the endpoint a freshly registered account uses to bootstrap itself, so the guard
     * is authentication alone: the caller starts a tenant of their own, touches no existing one,
     * and becomes its system-admin. The billing rule lives in {@code OrganizationService}, which
     * lets a user create their first organization without a plan and counts it toward the
     * CREATE_ORGANIZATION limit that governs every one after it. Gating the first creation on a subscription left a self-registered
     * account with nothing it could do, which is what the onboarding screen walked into.
     *
     * organizationCreationDto DTO containing the details for the new organization.
     * @return A {@link ResponseEntity} with the created organization's simple DTO and HTTP status 201 (Created).
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated() and @organizationCreation.allows(authentication)")
    @Operation(
            summary = "Create an organization",
            description = "Creates an organization from a multipart request. The data part carries the "
                    + "organization details as JSON and the optional attachments part carries supporting "
                    + "files such as a logo. The caller becomes the organization's system admin. A "
                    + "user's first organization is part of signing up and needs no subscription. "
                    + "Each further one needs a plan whose CREATE_ORGANIZATION limit covers it, and that "
                    + "limit counts every organization the user has created that still exists, the first "
                    + "included. "
                    + "Where echno.identity.self-service-organizations is off, only a platform administrator "
                    + "may create one."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Organization created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid organization JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "402", description = "Caller already has an organization and their plan does not cover another"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller is not authenticated, or this stack lets only a platform administrator start an organization")
    })
    public ResponseEntity<OrganizationSimpleDto> createOrganization(
            @Parameter(schema = @Schema(implementation = OrganizationCreationDto.class))
            @RequestPart("data") String data,
            @RequestParam(value = "attachments",required = false)List<MultipartFile> attachments) throws JsonProcessingException {
        OrganizationCreationDto dto = jsonPartBinder.read(data, OrganizationCreationDto.class);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addOrganization(dto,attachments));
    }

    /**
     * Retrieves the organizations that the authenticated user is a member of.
     *
     * <p>This is the organization picker: it is called before a tenant has been chosen, so the
     * guard is authentication alone and deliberately not tenant-scoped. Any check reading
     * {@link org.tornotron.echno_backend.common.multitenancy.TenantContext} would be circular
     * here, because the caller is asking which tenants they may select. The result is narrowed
     * to the caller's own organizations by {@code OrganizationService.getAllOrganization},
     * which queries by the authenticated user's identity rather than trusting this guard.
     *
     * @return A {@link ResponseEntity} containing the list of organization DTOs and HTTP status 200 (OK).
     */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(
            summary = "List the current user's organizations",
            description = "Returns the organizations the caller is a member of. Any authenticated "
                    + "caller may request it and receives only their own organizations, those where "
                    + "they hold an employee record. No tenant needs to be selected first, since this "
                    + "is the endpoint that populates the organization picker."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "List of the caller's organizations, empty if they belong to none"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Caller is not authenticated")
    })
    public ResponseEntity<List<OrganizationDto>> readAllOrganizations() {
        return ResponseEntity.status(HttpStatus.OK).body(service.getAllOrganization());
    }

    /**
     * Lists the caller's organizations without their contents.
     *
     * <p>The same organizations as {@link #readAllOrganizations}, in the same order, carrying only
     * the organization's own fields. The full view carries every project in the organization, and
     * every project carries its team, its tasks and its attachments, so the picker this endpoint
     * populates was reading the whole tenant to render a name and a logo.
     *
     * <p>It is an addition, not a replacement. {@link #readAllOrganizations} is unchanged.
     *
     * @return A {@link ResponseEntity} containing the caller's organizations without their contents.
     */
    @GetMapping("/summary")
    @PreAuthorize("isAuthenticated()")
    @Operation(
            summary = "List the current user's organizations, without their contents",
            description = "Returns the same organizations as the full listing, carrying only each "
                    + "organization's own fields: no projects, no employees, no attachments. This "
                    + "is what an organization picker needs."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "List of the caller's organizations, empty if they belong to none"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Caller is not authenticated")
    })
    public ResponseEntity<List<OrganizationSimpleDto>> readAllOrganizationSummaries() {
        return ResponseEntity.status(HttpStatus.OK).body(service.getAllOrganizationsSummary());
    }

    /**
     * Retrieves a single organization by its ID.
     * Needs org-profile:read in the organization the path names, which every member holds.
     *
     * @param id The ID of the organization to retrieve.
     * @return A {@link ResponseEntity} containing the organization DTO and HTTP status 200 (OK).
     */
    @GetMapping("{id}")
    @PreAuthorize("@access.canIn(#id, 'org-profile', 'read')")
    @Operation(
            summary = "Get an organization by id",
            description = "Returns a single organization by its numeric id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Organization found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the organization's profile in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<?> readAnOrganization(@PathVariable Long id) {
        OrganizationDto organization = service.getAnOrganization(id);
        return new ResponseEntity<>(organization, HttpStatus.OK);
    }

    /**
     * Partially updates an existing organization.
     * Needs org-profile:edit in the organization the path names (the system admin and HR admin).
     *
     * @param id      The ID of the organization to update.
     * @return A {@link ResponseEntity} with the updated organization's simple DTO and HTTP status 200 (OK).
     */
    @PatchMapping(value = "{id}",consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.canIn(#id, 'org-profile', 'edit')")
    @Operation(
            summary = "Partially update an organization",
            description = "Applies the given field updates to the organization, from a multipart request. "
                    + "The optional data part carries the fields to change as JSON; the optional attachments "
                    + "part carries a replacement file for the given entityType, such as the organization "
                    + "logo."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Organization updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the organization's profile in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<OrganizationSimpleDto> partialUpdateAnOrganization(
            @Parameter(schema = @Schema(implementation = OrganizationUpdateFieldsDto.class))
            @RequestPart(value = "data", required = false) String data,
            @PathVariable Long id,
            @RequestParam(value = "attachments",required = false) List<MultipartFile> attachments,
            @RequestParam(value = "entityType",required = false,defaultValue = "ORGANIZATION_LOGO") String entityType) throws JsonProcessingException{
        Map<String, Object> updates = jsonPartBinder.readUpdates(data);
        return ResponseEntity.status(HttpStatus.OK).body(service.partialUpdateAnOrganization(updates,id,attachments,entityType));
    }

    /**
     * Reads the organization's consent to dataset export of its inspection evidence.
     * Requires the system-admin role in the organization.
     */
    @GetMapping("{id}/dataset-consent")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'read')")
    @Operation(
            summary = "Read the organization's dataset-consent flag",
            description = "Whether the organization has consented, in writing, to its inspection "
                    + "evidence being exported into the construction image dataset. Off by default."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The flag"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<DatasetConsentDto> readDatasetConsent(@PathVariable Long id) {
        return ResponseEntity.ok(service.getDatasetConsent(id));
    }

    /**
     * Records or withdraws the organization's consent to dataset export of its inspection
     * evidence. Requires the system-admin role in the organization; hr-admin, who may edit the
     * organization's other fields, may not make this statement.
     */
    @PutMapping("{id}/dataset-consent")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'edit')")
    @Operation(
            summary = "Set the organization's dataset-consent flag",
            description = "Records (true) or withdraws (false) the client's written consent to its "
                    + "inspection evidence being exported into the construction image dataset. The "
                    + "export job includes an organization only while this is true."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The flag as stored"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The body carries no datasetConsent value"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<DatasetConsentDto> setDatasetConsent(@PathVariable Long id,
                                                               @Valid @RequestBody DatasetConsentUpdateDto body) {
        return ResponseEntity.ok(service.setDatasetConsent(id, body.datasetConsent()));
    }

    /**
     * Reads how the organization's document numbers are written: its prefix and whether numbers
     * carry the month. Requires the system-admin role in the organization.
     */
    @GetMapping("{id}/document-numbering")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'read')")
    @Operation(
            summary = "Read the organization's document numbering",
            description = "The prefix every new document number opens with and whether numbers carry the "
                    + "document date's month, with an example purchase order and GST invoice number dated "
                    + "today. A number reads SCH-PO-0042/2027, or SCH-PO-0042/03/2027 with the month; a GST "
                    + "invoice reads SCH/0123/2027 and never carries the month."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The settings"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<DocumentNumberingDto> readDocumentNumbering(@PathVariable Long id) {
        return ResponseEntity.ok(documentNumbering.get(id));
    }

    /**
     * Sets the organization's document number prefix and month flag. Requires the system-admin
     * role in the organization: the prefix goes on its invoices, so hr-admin, who may edit the
     * organization's other fields, may not change it. Applies to documents numbered afterwards
     * only.
     */
    @PutMapping("{id}/document-numbering")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'edit')")
    @Operation(
            summary = "Set the organization's document numbering",
            description = "Sets the prefix (2 to 5 uppercase letters or digits) and whether numbers carry the "
                    + "document date's month. Only documents numbered after the change use the new settings; "
                    + "every number already issued keeps its shape. The sequence of each document type runs on "
                    + "unchanged."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The settings as stored"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The prefix is missing or not 2 to 5 uppercase letters or digits, or includeMonth is missing"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<DocumentNumberingDto> setDocumentNumbering(@PathVariable Long id,
                                                                     @Valid @RequestBody DocumentNumberingUpdateDto body) {
        return ResponseEntity.ok(documentNumbering.update(id, body.prefix(), body.includeMonth()));
    }

    /**
     * Reads whether an open client remark holds its item in the organization.
     */
    @GetMapping("{id}/client-remarks-setting")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'read')")
    @Operation(
            summary = "Read the organization's client-remarks setting",
            description = "Whether an open client remark holds the task, inspection or bill it was left on, so "
                    + "staff cannot change or add to it until the remark is resolved. On by default."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The setting"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<ClientRemarksSettingDto> readClientRemarksSetting(@PathVariable Long id) {
        return ResponseEntity.ok(service.getClientRemarksSetting(id));
    }

    /**
     * Sets whether an open client remark holds its item in the organization.
     */
    @PutMapping("{id}/client-remarks-setting")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'edit')")
    @Operation(
            summary = "Set the organization's client-remarks setting",
            description = "True holds an item while it has an open client remark: staff writes to it are refused "
                    + "with 409 until the remark is resolved. False only records and routes remarks."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The setting as stored"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The body carries no blockChanges value"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<ClientRemarksSettingDto> setClientRemarksSetting(@PathVariable Long id,
                                                                           @Valid @RequestBody ClientRemarksSettingUpdateDto body) {
        return ResponseEntity.ok(service.setClientRemarksSetting(id, body.blockChanges()));
    }

    /**
     * Deletes an organization by its ID.
     * Needs org-admin:delete in the organization the path names (the system admin).
     *
     * @param id The ID of the organization to delete.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @DeleteMapping("{id}")
    @PreAuthorize("@access.canIn(#id, 'org-admin', 'delete')")
    @Operation(
            summary = "Delete an organization",
            description = "Deletes the organization with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Organization deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to the organization's administration in the organization the path names"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<ApiResponse> deleteOrganization(@PathVariable Long id) {
        service.deleteAnOrganization(id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Organization with id: " + id + " deleted"));
    }
}

