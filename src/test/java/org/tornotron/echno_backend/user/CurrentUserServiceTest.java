package org.tornotron.echno_backend.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.invitation.IdentityLinkService;
import org.tornotron.echno_backend.user.dto.UserDto;

/**
 * The current-user lookup behind both "who am I" endpoints links accepted invitations first, and still
 * answers someone who already has a user when the identity provider cannot be asked.
 */
class CurrentUserServiceTest {

    private final IdentityLinkService identityLinks = mock(IdentityLinkService.class);
    private final UserContextService userContext = mock(UserContextService.class);
    private final UserService users = mock(UserService.class);
    private final CurrentUserService currentUser = new CurrentUserService(identityLinks, userContext, users);

    private UserDto user(long id) {
        UserDto dto = new UserDto(
                id,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        when(users.getCurrentUserDto(id)).thenReturn(dto);
        return dto;
    }

    @Test
    void aLinkedInvitationAnswersWithTheUserItMade() {
        UserDto linked = user(7L);
        when(identityLinks.reconcileCurrent()).thenReturn(Optional.of(7L));

        assertThat(currentUser.currentUser()).isSameAs(linked);
    }

    @Test
    void anExistingUserIsAnsweredWhenTheProviderCannotBeAsked() {
        UserDto existing = user(3L);
        when(identityLinks.reconcileCurrent()).thenThrow(new IllegalStateException("provider unavailable"));
        when(userContext.getCurrentUserId()).thenReturn(3L);

        assertThat(currentUser.currentUser()).isSameAs(existing);
    }
}
