package org.tornotron.echno_backend.invitation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.identity.ExternalInvitationId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.user.CurrentUserService;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.UserController;
import org.tornotron.echno_backend.user.UserControllerWeb;
import org.tornotron.echno_backend.user.UserService;
import org.tornotron.echno_backend.user.dto.UserDto;
import org.tornotron.echno_backend.user.mapper.UserMapperImpl;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The mobile "who am I" lookup ({@code GET /api/v1/user}) links an accepted invitation exactly as the
 * web one ({@code GET /api/v1/user/web}) does. Before, only the web lookup did, so a person invited and
 * signing in on Android was "not found" on every attempt and never became an employee.
 */
@Import({CurrentUserService.class, UserService.class, UserMapperImpl.class, org.tornotron.echno_backend.support.StaffReaderView.class})
class CurrentUserInvitationIT extends InvitationITSupport {

    private final String invited = "invited.mobile." + System.nanoTime() + "@example.test";

    @Autowired
    private CurrentUserService currentUser;
    @Autowired
    private UserService userService;
    @Autowired
    private UserContextService userContext;

    @MockitoBean
    private AttachmentService attachmentService;
    @MockitoBean
    private OrganizationMapper organizationMapper;

    private UserController mobile() {
        return new UserController(userService, userContext, currentUser);
    }

    private UserControllerWeb web() {
        return new UserControllerWeb(userService, null, userContext, currentUser);
    }

    /** An invitation from a System Admin of the current organization, sent and then accepted at the provider. */
    private ExternalUserId acceptedInvitation() {
        signedInAs(OrgRole.SYSTEM_ADMIN);
        UUID id = invitations.invite(invitation(invited)).id();
        delivery.send(id);
        return provider.acceptInvitation(new ExternalInvitationId(providerIdOf(id)), invited);
    }

    /** The invited person signs in: a bearer token for their account, as the resource server builds one. */
    private void signedInWithTokenFor(ExternalUserId account) {
        Jwt token = Jwt.withTokenValue("token").header("alg", "none")
                .subject(account.value()).claim("email", invited).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    private List<Long> organizationsEmploying(Long userId) {
        em.flush();
        return jdbc.queryForList("SELECT organization_id FROM employee WHERE user_id = ? ORDER BY id", Long.class, userId);
    }

    @Test
    void theMobileLookupMakesAnInvitedPersonAnEmployee() {
        ExternalUserId account = acceptedInvitation();
        signedInWithTokenFor(account);

        UserDto me = mobile().readAnUser().getBody();

        assertThat(me).isNotNull();
        assertThat(me.email()).isEqualTo(invited);
        assertThat(organizationsEmploying(me.id())).containsExactly(organization.getId());
        assertThat(jdbc.queryForObject("SELECT status FROM invitation WHERE email = ?", String.class, invited))
                .isEqualTo("ACCEPTED");
    }

    @Test
    void bothLookupsAnswerTheSameUserAndLinkOnlyOnce() {
        ExternalUserId account = acceptedInvitation();
        signedInWithTokenFor(account);

        UserDto fromMobile = mobile().readAnUser().getBody();
        UserDto fromWeb = web().getCurrentUser().getBody();

        assertThat(fromMobile).isNotNull();
        assertThat(fromWeb).isNotNull();
        assertThat(fromWeb.id()).isEqualTo(fromMobile.id());
        assertThat(organizationsEmploying(fromMobile.id())).hasSize(1);
    }
}
