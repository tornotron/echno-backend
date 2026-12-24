package org.tornotron.echno_backend.user;

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.invitation.IdentityLinkService;
import org.tornotron.echno_backend.user.dto.UserDto;

/**
 * The "who am I" lookup both current-user endpoints answer through, the web one and the mobile one.
 * It links any invitation the caller accepted before reading their user, so an invited person becomes
 * an employee on their first sign-in whichever app they use.
 */
@Service
public class CurrentUserService {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserService.class);

    private final IdentityLinkService identityLinks;
    private final UserContextService userContext;
    private final UserService users;

    public CurrentUserService(IdentityLinkService identityLinks, UserContextService userContext, UserService users) {
        this.identityLinks = identityLinks;
        this.userContext = userContext;
        this.users = users;
    }

    /**
     * The signed-in caller's user, after linking every invitation they accepted that Echno has not
     * linked yet. When the identity provider cannot be asked, nothing is linked and someone who
     * already has a user still gets it; the next sign-in tries the invitations again.
     */
    public UserDto currentUser() {
        return users.getCurrentUserDto(reconciled().orElseGet(userContext::getCurrentUserId));
    }

    private Optional<Long> reconciled() {
        try {
            return identityLinks.reconcileCurrent();
        } catch (RuntimeException providerUnavailable) {
            log.warn("Could not check the caller's accepted invitations; answering from their existing user: {}",
                    providerUnavailable.getMessage());
            return Optional.empty();
        }
    }
}
