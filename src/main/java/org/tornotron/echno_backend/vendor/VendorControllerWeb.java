package org.tornotron.echno_backend.vendor;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.vendor.dto.*;


@RestController
@RequestMapping("/api/v1/vendors/web")
@Validated
@Tag(
        name = "Vendors (Web)",
        description = "Web-console counterpart of the vendors API, gated by organization role for the "
                + "current tenant instead of by the flat vendor authorities used by the mobile variant. "
                + "Naming a vendor and reaching its contacts are open to the system-admin and store-keeper "
                + "roles, because a delivery has to say who brought it; the vendor summary, tax "
                + "identifiers, bank accounts and payment terms are commercial rather than stores "
                + "information and stay with system-admin, as do all vendor writes. Covers create, "
                + "browse, search, update, delete and summary operations for vendors and their contacts, "
                + "tax identifiers, bank accounts and payment terms, for use from the admin web console."
)
public class VendorControllerWeb {

    private final VendorService vendorService;
    private final VendorStatsService vendorStatsService;
    private final VendorSummaryService vendorSummaryService;

    public VendorControllerWeb(VendorService vendorService, VendorSummaryService vendorSummaryService,
                               VendorStatsService vendorStatsService) {
        this.vendorService = vendorService;
        this.vendorSummaryService = vendorSummaryService;
        this.vendorStatsService = vendorStatsService;
    }

    @GetMapping("/stats")
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "Get vendor figures",
            description = "Counts of the vendors of the organization, the same vendors the listing returns, by status and "
                    + "type, with the value ordered on the purchase orders and the amount owed on the payables "
                    + "the caller can see. A money figure is null when the caller may read none of its records."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Figures returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors")
    })
    public ResponseEntity<VendorStatsDto> getVendorStats() {
        return ResponseEntity.ok(vendorStatsService.stats());
    }

    // ==================== Vendor Endpoints ====================

    @PostMapping
    @PreAuthorize("@access.can('vendors', 'create')")
    @Operation(
            summary = "Create a vendor",
            description = "Creates a vendor record in the current tenant with its identifying details."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Vendor created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors")
    })
    public ResponseEntity<VendorDto> createVendor(@Valid @RequestBody VendorCreationDto creationDto) {
        VendorDto created = vendorService.createVendor(creationDto);
        return new ResponseEntity<>(created, HttpStatus.CREATED);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "Get a vendor by id",
            description = "Returns a single vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Vendor found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorDto> getVendorById(@PathVariable Long id) {
        VendorDto vendor = vendorService.getVendorById(id);
        return ResponseEntity.ok(vendor);
    }

    @GetMapping
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "List vendors",
            description = "Returns the vendors one page at a time, paged in the database, ordered by name. With no page size named, a page holds up to 500 rows; read totalPages for the rest."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Vendors returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors")
    })
    public ResponseEntity<PageResponse<VendorDto>> getAllVendors(
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(vendorService.getAllVendors(
                page.getPageNo(), page.getPageSize())));
    }

    @GetMapping("/all")
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "List vendors (paged)",
            description = "Returns a single page of vendors controlled by the pageNo and pageSize parameters."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of vendors returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors")
    })
    public ResponseEntity<PageResponse<VendorDto>> getAllVendorsPaginated(
            @Valid @ParameterObject PageQuery pageQuery
    ) {
        Page<VendorDto> vendors = vendorService.getAllVendors(pageQuery.getPageNo(), pageQuery.getPageSize());
        return ResponseEntity.ok(PageResponse.of(vendors));
    }

    @GetMapping("/search")
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "Search vendors by name",
            description = "Returns vendors whose name matches the given search term, ordered by name."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Matching vendors returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors")
    })
    public ResponseEntity<PageResponse<VendorDto>> searchVendors(
            @RequestParam String name,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(vendorService.searchVendorsByName(
                name, page.getPageNo(), page.getPageSize())));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("@access.can('vendors', 'edit')")
    @Operation(
            summary = "Update a vendor",
            description = "Replaces the details of the vendor with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Vendor updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorDto> updateVendor(
            @PathVariable Long id,
            @Valid @RequestBody VendorCreationDto updateDto
    ) {
        VendorDto updated = vendorService.updateVendor(id, updateDto);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@access.can('vendors', 'delete')")
    @Operation(
            summary = "Delete a vendor",
            description = "Deletes the vendor with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Vendor deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<ApiResponse> deleteVendor(@PathVariable Long id) {
        vendorService.deleteVendor(id);
        return ResponseEntity.ok(new ApiResponse("Vendor with id: " + id + " deleted successfully"));
    }

    // ==================== Summary Endpoint ====================

    @GetMapping("/{vendorId}/summary")
    @PreAuthorize("@access.can('vendors', 'read-financials')")
    @Operation(
            summary = "Get a vendor summary",
            description = "Returns aggregated summary figures for the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Vendor summary returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read a vendor's financial details"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorSummaryDto> getVendorSummary(@PathVariable Long vendorId) {
        return ResponseEntity.ok(vendorSummaryService.getVendorSummary(vendorId));
    }

    // ==================== Contact Endpoints ====================

    @GetMapping("/{vendorId}/contacts")
    @PreAuthorize("@access.can('vendors', 'read')")
    @Operation(
            summary = "List vendor contacts",
            description = "Returns the contacts recorded for the given vendor, oldest first."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Contacts returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<PageResponse<VendorContactDto>> getContacts(
            @PathVariable Long vendorId,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.ofList(vendorService.getContactsByVendorId(vendorId), page));
    }

    @PostMapping("/{vendorId}/contacts")
    @PreAuthorize("@access.can('vendors', 'create')")
    @Operation(
            summary = "Add a vendor contact",
            description = "Adds a contact to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Contact created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorContactDto> addContact(
            @PathVariable Long vendorId,
            @Valid @RequestBody VendorContactCreationDto dto
    ) {
        return new ResponseEntity<>(vendorService.addContact(vendorId, dto), HttpStatus.CREATED);
    }

    @PatchMapping("/{vendorId}/contacts/{contactId}")
    @PreAuthorize("@access.can('vendors', 'edit')")
    @Operation(
            summary = "Update a vendor contact",
            description = "Replaces the details of a contact belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Contact updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or contact with the given id")
    })
    public ResponseEntity<VendorContactDto> updateContact(
            @PathVariable Long vendorId,
            @PathVariable Long contactId,
            @Valid @RequestBody VendorContactCreationDto dto
    ) {
        return ResponseEntity.ok(vendorService.updateContact(vendorId, contactId, dto));
    }

    @DeleteMapping("/{vendorId}/contacts/{contactId}")
    @PreAuthorize("@access.can('vendors', 'delete')")
    @Operation(
            summary = "Delete a vendor contact",
            description = "Deletes a contact belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Contact deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or contact with the given id")
    })
    public ResponseEntity<ApiResponse> deleteContact(
            @PathVariable Long vendorId,
            @PathVariable Long contactId
    ) {
        vendorService.deleteContact(vendorId, contactId);
        return ResponseEntity.ok(new ApiResponse("Contact deleted successfully"));
    }

    // ==================== Tax Identifier Endpoints ====================

    @GetMapping("/{vendorId}/tax-identifiers")
    @PreAuthorize("@access.can('vendors', 'read-financials')")
    @Operation(
            summary = "List vendor tax identifiers",
            description = "Returns the tax identifiers recorded for the given vendor, oldest first."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Tax identifiers returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read a vendor's financial details"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<PageResponse<VendorTaxIdentifierDto>> getTaxIdentifiers(
            @PathVariable Long vendorId,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.ofList(vendorService.getTaxIdentifiersByVendorId(vendorId), page));
    }

    @PostMapping("/{vendorId}/tax-identifiers")
    @PreAuthorize("@access.can('vendors', 'create')")
    @Operation(
            summary = "Add a vendor tax identifier",
            description = "Adds a tax identifier to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Tax identifier created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorTaxIdentifierDto> addTaxIdentifier(
            @PathVariable Long vendorId,
            @Valid @RequestBody VendorTaxIdentifierCreationDto dto
    ) {
        return new ResponseEntity<>(vendorService.addTaxIdentifier(vendorId, dto), HttpStatus.CREATED);
    }

    @PatchMapping("/{vendorId}/tax-identifiers/{taxIdId}")
    @PreAuthorize("@access.can('vendors', 'edit')")
    @Operation(
            summary = "Update a vendor tax identifier",
            description = "Replaces the details of a tax identifier belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Tax identifier updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or tax identifier with the given id")
    })
    public ResponseEntity<VendorTaxIdentifierDto> updateTaxIdentifier(
            @PathVariable Long vendorId,
            @PathVariable Long taxIdId,
            @Valid @RequestBody VendorTaxIdentifierCreationDto dto
    ) {
        return ResponseEntity.ok(vendorService.updateTaxIdentifier(vendorId, taxIdId, dto));
    }

    @DeleteMapping("/{vendorId}/tax-identifiers/{taxIdId}")
    @PreAuthorize("@access.can('vendors', 'delete')")
    @Operation(
            summary = "Delete a vendor tax identifier",
            description = "Deletes a tax identifier belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Tax identifier deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or tax identifier with the given id")
    })
    public ResponseEntity<ApiResponse> deleteTaxIdentifier(
            @PathVariable Long vendorId,
            @PathVariable Long taxIdId
    ) {
        vendorService.deleteTaxIdentifier(vendorId, taxIdId);
        return ResponseEntity.ok(new ApiResponse("Tax identifier deleted successfully"));
    }

    // ==================== Bank Account Endpoints ====================

    @GetMapping("/{vendorId}/bank-accounts")
    @PreAuthorize("@access.can('vendors', 'read-financials')")
    @Operation(
            summary = "List vendor bank accounts",
            description = "Returns the bank accounts recorded for the given vendor, oldest first."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Bank accounts returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read a vendor's financial details"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<PageResponse<VendorBankAccountDto>> getBankAccounts(
            @PathVariable Long vendorId,
            @Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.ofList(vendorService.getBankAccountsByVendorId(vendorId), page));
    }

    @PostMapping("/{vendorId}/bank-accounts")
    @PreAuthorize("@access.can('vendors', 'create')")
    @Operation(
            summary = "Add a vendor bank account",
            description = "Adds a bank account to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Bank account created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorBankAccountDto> addBankAccount(
            @PathVariable Long vendorId,
            @Valid @RequestBody VendorBankAccountCreationDto dto
    ) {
        return new ResponseEntity<>(vendorService.addBankAccount(vendorId, dto), HttpStatus.CREATED);
    }

    @PatchMapping("/{vendorId}/bank-accounts/{accountId}")
    @PreAuthorize("@access.can('vendors', 'edit')")
    @Operation(
            summary = "Update a vendor bank account",
            description = "Replaces the details of a bank account belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Bank account updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or bank account with the given id")
    })
    public ResponseEntity<VendorBankAccountDto> updateBankAccount(
            @PathVariable Long vendorId,
            @PathVariable Long accountId,
            @Valid @RequestBody VendorBankAccountCreationDto dto
    ) {
        return ResponseEntity.ok(vendorService.updateBankAccount(vendorId, accountId, dto));
    }

    @DeleteMapping("/{vendorId}/bank-accounts/{accountId}")
    @PreAuthorize("@access.can('vendors', 'delete')")
    @Operation(
            summary = "Delete a vendor bank account",
            description = "Deletes a bank account belonging to the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Bank account deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor or bank account with the given id")
    })
    public ResponseEntity<ApiResponse> deleteBankAccount(
            @PathVariable Long vendorId,
            @PathVariable Long accountId
    ) {
        vendorService.deleteBankAccount(vendorId, accountId);
        return ResponseEntity.ok(new ApiResponse("Bank account deleted successfully"));
    }

    // ==================== Payment Terms Endpoints ====================

    @GetMapping("/{vendorId}/payment-terms")
    @PreAuthorize("@access.can('vendors', 'read-financials')")
    @Operation(
            summary = "Get vendor payment terms",
            description = "Returns the payment terms recorded for the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Payment terms returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read a vendor's financial details"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorPaymentTermsDto> getPaymentTerms(@PathVariable Long vendorId) {
        return ResponseEntity.ok(vendorService.getPaymentTermsByVendorId(vendorId));
    }

    @PutMapping("/{vendorId}/payment-terms")
    @PreAuthorize("@access.can('vendors', 'edit')")
    @Operation(
            summary = "Set vendor payment terms",
            description = "Sets or replaces the payment terms for the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Payment terms set"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<VendorPaymentTermsDto> setPaymentTerms(
            @PathVariable Long vendorId,
            @Valid @RequestBody VendorPaymentTermsCreationDto dto
    ) {
        return ResponseEntity.ok(vendorService.setPaymentTerms(vendorId, dto));
    }

    @DeleteMapping("/{vendorId}/payment-terms")
    @PreAuthorize("@access.can('vendors', 'delete')")
    @Operation(
            summary = "Delete vendor payment terms",
            description = "Deletes the payment terms recorded for the given vendor."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Payment terms deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to vendors"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No vendor with the given id")
    })
    public ResponseEntity<ApiResponse> deletePaymentTerms(@PathVariable Long vendorId) {
        vendorService.deletePaymentTerms(vendorId);
        return ResponseEntity.ok(new ApiResponse("Payment terms deleted successfully"));
    }
}
