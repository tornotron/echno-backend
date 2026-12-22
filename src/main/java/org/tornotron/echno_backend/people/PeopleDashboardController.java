package org.tornotron.echno_backend.people;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.people.service.PeopleDashboardService;

/**
 * Serves {@link PeopleDashboardControllerWeb}'s endpoint on the tenant API path the mobile client
 * calls. The handler and its guard are inherited, so the two paths cannot answer differently.
 */
@RestController
@Validated
@RequestMapping("/api/v1/people")
@Tag(
        name = "People Dashboard",
        description = "The tenant API path of the endpoint under /api/v1/people/web, for the mobile client. Same "
                + "handler, shape and access rules; send X-Organization-Id to pick the organization."
)
public class PeopleDashboardController extends PeopleDashboardControllerWeb {

    public PeopleDashboardController(PeopleDashboardService dashboardService) {
        super(dashboardService);
    }
}
