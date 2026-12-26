package org.tornotron.echno_backend.common.identity.task;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.UserIdentityLookup;
import org.tornotron.echno_backend.modules.access.api.SystemAdminGranted;

/**
 * Asks for a new System Admin's second factor as soon as they are given the role, where the provider is
 * one Echno asks it of (see {@link org.tornotron.echno_backend.common.identity.AdminSecondFactor}), so
 * they need not wait for the startup enrolment. The request joins the grant's transaction through
 * {@link IdentityTaskQueue}: a grant that rolls back asks for nothing, and the provider is called after
 * it commits, so whatever the provider does the grant stands. A provider without the extra, such as
 * WorkOS, is never asked.
 */
@Component
@Slf4j
public class AdminSecondFactorOnGrant {

    private final IdentityProvider provider;
    private final UserIdentityLookup identities;
    private final IdentityTaskQueue queue;

    public AdminSecondFactorOnGrant(IdentityProvider provider, UserIdentityLookup identities, IdentityTaskQueue queue) {
        this.provider = provider;
        this.identities = identities;
        this.queue = queue;
    }

    @EventListener
    void onGrant(SystemAdminGranted granted) {
        if (provider.capabilities().adminSecondFactor().isEmpty()) {
            return;
        }
        identities.accountOfEmployee(granted.employeeId()).ifPresentOrElse(queue::requireSecondFactor,
                () -> log.info("System Admin employee {} in organization {} has no sign-in account yet; the "
                        + "startup enrolment asks for their second factor once they have one",
                        granted.employeeId(), granted.organizationId()));
    }
}
