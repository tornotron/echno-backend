package org.tornotron.echno_backend.invitation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.employee.TeamAccess;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The bulk endpoints ask for what a single invitation asks for, and refuse an oversized list up front. */
@WebMvcTest(BulkInvitationControllerWeb.class)
@Import(InvitationControllerAuthzTest.TestSecurityConfig.class)
class BulkInvitationControllerAuthzTest {

    private static final String BODY = """
            {"roleId": null, "rows": [{"rowNumber": 2, "name": "Ravi", "email": "ravi@example.test"}]}
            """;

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private BulkInvitationService bulk;
    @MockitoBean(name = "access")
    private AccessGuard access;
    @MockitoBean(name = "teamAccess")
    private TeamAccess teamAccess;
    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;
    @MockitoBean
    private RPTCache rptCache;

    private void mayInvite(boolean allowed) {
        when(access.can("team", "invite")).thenReturn(allowed);
        when(teamAccess.acrossOrganization("invite")).thenReturn(allowed);
    }

    private static MockMultipartFile file() {
        return new MockMultipartFile("file", "people.csv", "text/csv", "Name,Email\nA,a@example.test\n".getBytes());
    }

    @Test
    void aCallerWhoMayNotInviteIsRefusedEverywhere() throws Exception {
        mayInvite(false);

        mockMvc.perform(get("/api/v1/invitations/web/bulk/template").with(jwt())).andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/invitations/web/bulk/preview").file(file()).with(jwt()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/invitations/web/bulk").contentType(MediaType.APPLICATION_JSON).content(BODY)
                .with(jwt())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/invitations/web/bulk/imports").with(jwt())).andExpect(status().isForbidden());
        verifyNoInteractions(bulk);
    }

    @Test
    void aCallerWhoMayInviteGetsTheTemplateAndReachesTheService() throws Exception {
        mayInvite(true);

        mockMvc.perform(get("/api/v1/invitations/web/bulk/template").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(BulkInvitationControllerWeb.XLSX))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"employee-invitations.xlsx\""));
        mockMvc.perform(multipart("/api/v1/invitations/web/bulk/preview").file(file()).with(jwt()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/invitations/web/bulk").contentType(MediaType.APPLICATION_JSON).content(BODY)
                .with(jwt())).andExpect(status().isOk());
        when(bulk.imports(any())).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));
        mockMvc.perform(get("/api/v1/invitations/web/bulk/imports").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void aFileNameOverTwoHundredFiftyFiveCharactersIsRefusedBeforeTheService() throws Exception {
        mayInvite(true);
        String body = """
                {"rows": [{"rowNumber": 2, "name": "Ravi", "email": "ravi@example.test"}], "fileName": "%s.csv"}
                """.formatted("a".repeat(252));

        mockMvc.perform(post("/api/v1/invitations/web/bulk").contentType(MediaType.APPLICATION_JSON).content(body)
                .with(jwt())).andExpect(status().isBadRequest());
        verifyNoInteractions(bulk);
    }

    @Test
    void anEmptyListOrOneOverFiveHundredIsRefusedBeforeTheService() throws Exception {
        mayInvite(true);
        String rows = IntStream.rangeClosed(1, 501)
                .mapToObj(i -> "{\"rowNumber\": " + (i + 1) + ", \"name\": \"P\", \"email\": \"p" + i + "@example.test\"}")
                .collect(Collectors.joining(","));

        mockMvc.perform(post("/api/v1/invitations/web/bulk").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rows\": []}").with(jwt())).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/invitations/web/bulk").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rows\": [" + rows + "]}").with(jwt())).andExpect(status().isBadRequest());
        verifyNoInteractions(bulk);
    }
}
