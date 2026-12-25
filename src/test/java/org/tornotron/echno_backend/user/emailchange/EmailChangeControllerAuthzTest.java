package org.tornotron.echno_backend.user.emailchange;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.employee.TeamAccess;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Any member asks for and cancels their own change; only a caller who manages user accounts across
 * the organization (the System Admin) lists and decides them.
 */
@WebMvcTest(EmailChangeControllerWeb.class)
@Import(EmailChangeControllerAuthzTest.TestSecurityConfig.class)
class EmailChangeControllerAuthzTest {

    private static final String BASE = "/api/v1/email-change-requests/web";
    private static final String BODY = """
            {"newEmail": "asha.new@example.test"}
            """;

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private EmailChangeService emailChanges;
    @MockitoBean(name = "access")
    private AccessGuard access;
    @MockitoBean(name = "teamAccess")
    private TeamAccess teamAccess;
    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;
    @MockitoBean
    private RPTCache rptCache;

    private void caller(boolean member, boolean managesAccounts) {
        when(access.isMember()).thenReturn(member);
        when(access.can("team", "manage-user-accounts")).thenReturn(managesAccounts);
        when(teamAccess.acrossOrganization("manage-user-accounts")).thenReturn(managesAccounts);
    }

    @Test
    void aMemberAsksForAndCancelsTheirOwnChange() throws Exception {
        caller(true, false);
        UUID id = UUID.randomUUID();

        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY).with(jwt()))
                .andExpect(status().isCreated());
        mockMvc.perform(get(BASE + "/mine").with(jwt())).andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/cancel").with(jwt())).andExpect(status().isOk());
        verify(emailChanges).request("asha.new@example.test");
    }

    @Test
    void aMemberWhoDoesNotManageAccountsCannotListOrDecide() throws Exception {
        caller(true, false);
        UUID id = UUID.randomUUID();

        mockMvc.perform(get(BASE).with(jwt())).andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + id + "/approve").with(jwt())).andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + id + "/reject").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"no\"}").with(jwt())).andExpect(status().isForbidden());
        verify(emailChanges, never()).approve(any());
        verify(emailChanges, never()).reject(any(), anyString());
    }

    @Test
    void aSystemAdminListsAndDecides() throws Exception {
        caller(true, true);
        UUID id = UUID.randomUUID();

        mockMvc.perform(get(BASE).param("status", "PENDING").with(jwt())).andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/approve").with(jwt())).andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/reject").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Use the company address\"}").with(jwt())).andExpect(status().isOk());
        verify(emailChanges).approve(id);
        verify(emailChanges).reject(id, "Use the company address");
    }

    @Test
    void someoneOutsideTheOrganizationReachesNothing() throws Exception {
        caller(false, false);

        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY).with(jwt()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/mine").with(jwt())).andExpect(status().isForbidden());
        verifyNoInteractions(emailChanges);
    }

    @Test
    void anInvalidAddressIsRefusedBeforeTheService() throws Exception {
        caller(true, false);

        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("asha.new@example.test", "not-an-address")).with(jwt()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(emailChanges);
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
