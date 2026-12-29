package org.tornotron.echno_backend.leave;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves every endpoint of {@link LeaveRequestDocumentControllerWeb} on the tenant API path the
 * mobile client calls. The handlers and their {@code @PreAuthorize} guards are inherited rather
 * than copied, so the two paths cannot come to answer differently.
 */
@RestController
@Validated
@RequestMapping("/api/v1/leave-requests/request-id/{requestId}/attachments")
@Tag(
        name = "Leave Request Documents",
        description = "The tenant API path of the endpoints under "
                + "/api/v1/leave-requests/web/request-id/{requestId}/attachments, for the mobile client. Same "
                + "handlers, shapes and access rules; send X-Organization-Id to pick the organization."
)
public class LeaveRequestDocumentController extends LeaveRequestDocumentControllerWeb {

    public LeaveRequestDocumentController(LeaveRequestDocumentService documentService) {
        super(documentService);
    }
}
