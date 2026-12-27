package org.tornotron.echno_backend.enquiry;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/public/enquiries")
@RequiredArgsConstructor
@Tag(name = "Public enquiries", description = "The website's contact and demo forms. No sign-in.")
public class PublicEnquiryController {

    /** The visitor's address, as Cloudflare names it; the web application's server passes it on. */
    static final String CLIENT_ADDRESS_HEADER = "CF-Connecting-IP";

    private final EnquiryService service;

    @PostMapping
    @PreAuthorize("permitAll()")
    @SecurityRequirements
    @Operation(
            summary = "Send a website enquiry",
            description = "Stores the submission and emails it to the configured recipient, with the "
                    + "visitor's address as Reply-To. Open to unauthenticated callers, rate limited per "
                    + "client address and overall, and capped at 16 KB."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Accepted"),
            @ApiResponse(responseCode = "400", description = "A field failed validation"),
            @ApiResponse(responseCode = "413", description = "The body is too large, or states no length"),
            @ApiResponse(responseCode = "429", description = "Too many enquiries; Retry-After says when")
    })
    public ResponseEntity<Void> submit(@Valid @RequestBody EnquiryRequest request, HttpServletRequest http) {
        String address = http.getHeader(CLIENT_ADDRESS_HEADER);
        if (address == null || address.isBlank() || address.length() > 64) {
            address = http.getRemoteAddr();
        }
        service.submit(request, address.trim());
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }
}
