package org.tornotron.echno_backend.modules.access.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;

/**
 * Serves {@link CurrentUserAccessControllerWeb} on the tenant API path the mobile client calls
 * (#1157), so the iOS and Android apps can hide what the user may not do. The handler and its
 * guard are inherited, so the two paths answer the same; when the twin controllers are collapsed
 * (#856), this class goes and the web class takes both paths.
 */
@RestController
@RequestMapping("/api/v1/access")
@Tag(
        name = "Access (Mobile)",
        description = "The tenant API path of GET /api/v1/access/web/current-user-access, for the mobile "
                + "client: every permission the caller holds in their current organization, as "
                + "<area>:<action> with the scopes each covers, in the vocabulary the server checks. "
                + "For deciding what to show; the server checks every request on its own. Send "
                + "X-Organization-Id to pick the organization."
)
public class CurrentUserAccessController extends CurrentUserAccessControllerWeb {

    public CurrentUserAccessController(CurrentAccessSubject current, AccessService access) {
        super(current, access);
    }
}
