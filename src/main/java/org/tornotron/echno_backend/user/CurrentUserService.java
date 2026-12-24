package org.tornotron.echno_backend.user;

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

    private final IdentityLinkService identityLinks;
    private final UserContextService userContext;
    private final UserService users;

    public CurrentUserService(IdentityLinkService identityLinks, UserContextService userContext, UserService users) {
        this.identityLinks = identityLinks;
        this.userContext = userContext;
        this.users = users;
    }

    /** The signed-in caller's user, after linking every invitation they accepted that Echno has not linked yet. */
    public UserDto currentUser() {
        Long userId = identityLinks.reconcileCurrent().orElseGet(userContext::getCurrentUserId);
        return users.getCurrentUserDto(userId);
    }
}
