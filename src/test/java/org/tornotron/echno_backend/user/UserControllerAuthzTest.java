package org.tornotron.echno_backend.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.TeamAccess;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-slice authorization tests locking in the phase-0 @PreAuthorize guards on
 * UserController and its web twin (the fixes that closed the open-registration cross-tenant chain).
 * Method security is enabled by a minimal test security config; @access and
 * @teamAccess are mocked so a caller the matrix refuses is forbidden and one it
 * allows is let through. Regression guard: if a @PreAuthorize is ever dropped, these fail.
 */
@WebMvcTest({UserController.class, UserControllerWeb.class})
@Import(UserControllerAuthzTest.TestSecurityConfig.class)
class UserControllerAuthzTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private UserContextService userContextService;

    @MockitoBean
    private CurrentUserService currentUserService;

    @MockitoBean
    private JsonPartBinder jsonPartBinder;

    // Named to match the @orgSecurity bean the @PreAuthorize SpEL references.
    @MockitoBean(name = "orgSecurity")
    private OrganizationSecurityService orgSecurity;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean(name = "teamAccess")
    private TeamAccess teamAccess;

    // Satisfies RPTExchangeFilter, a custom filter the web slice loads; unused here
    // because .with(jwt(...)) sets the authentication directly.
    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    // RPTExchangeFilter also depends on this cache; mocked for the same reason.
    @MockitoBean
    private RPTCache rptCache;

    @Test
    void readAllUsers_isForbidden_forANonAdminCaller() throws Exception {
        when(access.can(anyString(), anyString())).thenReturn(false);

        mockMvc.perform(get("/api/v1/user/all").with(jwt()))
                .andExpect(status().isForbidden());
    }

    @Test
    void readAllUsers_isOk_forAnAdminCaller() throws Exception {
        when(access.can("team", "read-user-accounts")).thenReturn(true);
        when(teamAccess.acrossOrganization("read-user-accounts")).thenReturn(true);
        when(userService.getAllUsers(anyInt(), anyInt())).thenReturn(Page.empty());

        mockMvc.perform(get("/api/v1/user/all").with(jwt()))
                .andExpect(status().isOk());
    }

    @Test
    void deleteUser_isForbidden_forANonAdminCaller() throws Exception {
        when(access.can(anyString(), anyString())).thenReturn(false);

        mockMvc.perform(delete("/api/v1/user/5").with(jwt()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteUser_isForbidden_forACallerWhoOnlyListsAccounts() throws Exception {
        when(access.can(anyString(), anyString())).thenReturn(false);
        when(access.can("team", "read-user-accounts")).thenReturn(true);
        when(teamAccess.acrossOrganization("read-user-accounts")).thenReturn(true);

        mockMvc.perform(delete("/api/v1/user/5").with(jwt()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteUser_isOk_forACallerWhoManagesAccounts() throws Exception {
        when(access.can("team", "manage-user-accounts")).thenReturn(true);
        when(teamAccess.acrossOrganization("manage-user-accounts")).thenReturn(true);

        mockMvc.perform(delete("/api/v1/user/5").with(jwt()))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/user", "/api/v1/user/web"})
    void organizationsPage_isForbidden_forAnotherUsersId(String base) throws Exception {
        when(orgSecurity.isSelfUser(5L)).thenReturn(true);
        when(access.can(anyString(), anyString())).thenReturn(false);

        mockMvc.perform(get(base + "/6/organizations/paginated").with(jwt()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(userService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/user", "/api/v1/user/web"})
    void organizationsPage_answersTheEnvelope_forTheCallersOwnId(String base) throws Exception {
        when(orgSecurity.isSelfUser(5L)).thenReturn(true);
        when(userContextService.getCurrentUserId()).thenReturn(5L);
        when(userService.getOwnOrganizations(5L, PageRequest.of(1, 2)))
                .thenReturn(new PageImpl<>(List.of(OrganizationDto.builder().build()), PageRequest.of(1, 2), 3));

        mockMvc.perform(get(base + "/5/organizations/paginated?page=1&size=2").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/user", "/api/v1/user/web"})
    void organizationsPage_readsTheTenantScopedList_forAnAdminAskingAboutAnotherUser(String base) throws Exception {
        when(userContextService.getCurrentUserId()).thenReturn(5L);
        when(access.can("team", "manage-user-accounts")).thenReturn(true);
        when(teamAccess.acrossOrganization("manage-user-accounts")).thenReturn(true);
        when(userService.getOrganizationsForCurrentUser(6L, PageRequest.of(0, 10)))
                .thenReturn(Page.empty(PageRequest.of(0, 10)));

        mockMvc.perform(get(base + "/6/organizations/paginated").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        verify(userService).getOrganizationsForCurrentUser(6L, PageRequest.of(0, 10));
        verify(userService, never()).getOwnOrganizations(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/user", "/api/v1/user/web"})
    void organizationsPage_isRejected_forAPageSizeBelowOne(String base) throws Exception {
        when(orgSecurity.isSelfUser(5L)).thenReturn(true);

        mockMvc.perform(get(base + "/5/organizations/paginated?pageSize=0").with(jwt()))
                .andExpect(status().isBadRequest());
    }

    @TestConfiguration
    @EnableMethodSecurity
    static class TestSecurityConfig {
        @Bean
        SecurityFilterChain testFilterChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
            return http.build();
        }
    }
}
