package org.tornotron.echno_backend.modules.inspections.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.modules.inspections.InspectionsModule;
import org.tornotron.echno_backend.modules.inspections.pdf.NcrReportPdfService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionReads;
import org.tornotron.echno_backend.modules.inspections.service.NcrService;

/**
 * Serves every endpoint of {@link NcrControllerWeb} on the tenant API path the mobile client calls
 * (#998). The handlers, and the {@code @PreAuthorize} on each, are inherited rather than
 * copied, so the two paths cannot come to answer differently. When the twin controllers are
 * collapsed (#856), this class goes and NcrControllerWeb takes both paths.
 */
@RestController
@RequireSubscription(feature = InspectionsModule.FEATURE_KEY)
@Validated
@RequestMapping("/api/v1/ncrs")
@Tag(
        name = "Non-conformance reports (Mobile)",
        description = "The tenant API path of the endpoints under /api/v1/ncrs/web, for the mobile client. "
                + "Same handlers, request and response shapes and organization-role guards as the web "
                + "endpoints; send X-Organization-Id to pick the organization."
)
public class NcrController extends NcrControllerWeb {

    public NcrController(NcrService service, NcrReportPdfService reportService, InspectionReads reads) {
        super(service, reportService, reads);
    }
}
