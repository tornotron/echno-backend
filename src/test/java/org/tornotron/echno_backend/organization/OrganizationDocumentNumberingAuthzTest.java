package org.tornotron.echno_backend.organization;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.tornotron.echno_backend.organization.dto.DocumentNumberingDto;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-slice authorization and validation test for the document numbering endpoints.
 *
 * <p>The prefix goes on the organization's invoices, so the guard is its system-admin alone, in the
 * organization the path names: hr-admin, who may edit the organization's other fields, is refused.
 * A refusal never reaches the service, and a prefix that is not 2 to 5 uppercase letters or digits
 * is a 400.
 */
@WebMvcTest(OrganizationWebController.class)
@Import({OrganizationDocumentNumberingAuthzTest.TestSecurityConfig.class, JsonPartBinder.class,
        PayloadValidator.class})
class OrganizationDocumentNumberingAuthzTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DocumentNumberingSettingsService documentNumbering;

    @MockitoBean
    private OrganizationService organizationService;

    @MockitoBean(name = "orgSecurity")
    private OrganizationSecurityService orgSecurity;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    private void systemAdminOf(long id, boolean admin) {
        when(access.canIn(id, "org-admin", "read")).thenReturn(admin);
        when(access.canIn(id, "org-admin", "edit")).thenReturn(admin);
    }

    private static DocumentNumberingDto settings(long id, String prefix, boolean month) {
        return new DocumentNumberingDto(id, prefix, month, prefix + "-PO-0042/2027", prefix + "/0123/2027");
    }

    @BeforeEach
    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void setDocumentNumbering_storesTheSettingsForTheOrganizationsSystemAdmin() throws Exception {
        systemAdminOf(7L, true);
        when(documentNumbering.update(7L, "SCH", true)).thenReturn(settings(7L, "SCH", true));

        mockMvc.perform(put("/api/v1/organization/web/7/document-numbering").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\": \"SCH\", \"includeMonth\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(7))
                .andExpect(jsonPath("$.prefix").value("SCH"))
                .andExpect(jsonPath("$.includeMonth").value(true));

        verify(documentNumbering).update(7L, "SCH", true);
    }

    @Test
    void setDocumentNumbering_isRefusedForAMemberWithoutTheSystemAdminRole() throws Exception {
        systemAdminOf(7L, false);

        mockMvc.perform(put("/api/v1/organization/web/7/document-numbering").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\": \"SCH\", \"includeMonth\": false}"))
                .andExpect(status().isForbidden());

        verify(documentNumbering, never()).update(anyLong(), anyString(), anyBoolean());
    }

    @Test
    void setDocumentNumbering_guardsOnTheOrganizationInThePath() throws Exception {
        systemAdminOf(7L, true);
        systemAdminOf(8L, false);

        mockMvc.perform(put("/api/v1/organization/web/8/document-numbering").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\": \"SCH\", \"includeMonth\": false}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(documentNumbering);
    }

    @Test
    void setDocumentNumbering_rejectsAPrefixThatIsNotTwoToFiveUppercaseLettersOrDigits() throws Exception {
        systemAdminOf(7L, true);

        for (String prefix : new String[]{"S", "ABCDEF", "sch", "SC-H", "SC H", ""}) {
            mockMvc.perform(put("/api/v1/organization/web/7/document-numbering").with(jwt())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"prefix\": \"" + prefix + "\", \"includeMonth\": false}"))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(documentNumbering);
    }

    @Test
    void setDocumentNumbering_rejectsABodyMissingEitherValue() throws Exception {
        systemAdminOf(7L, true);

        mockMvc.perform(put("/api/v1/organization/web/7/document-numbering").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\": \"SCH\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/organization/web/7/document-numbering").with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"includeMonth\": true}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(documentNumbering);
    }

    @Test
    void readDocumentNumbering_isOkForTheSystemAdminAndRefusedOtherwise() throws Exception {
        systemAdminOf(7L, true);
        when(documentNumbering.get(7L)).thenReturn(settings(7L, "SCH", false));

        mockMvc.perform(get("/api/v1/organization/web/7/document-numbering").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prefix").value("SCH"))
                .andExpect(jsonPath("$.exampleInvoiceNumber").value("SCH/0123/2027"));

        systemAdminOf(7L, false);
        mockMvc.perform(get("/api/v1/organization/web/7/document-numbering").with(jwt()))
                .andExpect(status().isForbidden());
    }

    @Test
    void setDocumentNumbering_isRefusedForAnAnonymousCaller() throws Exception {
        mockMvc.perform(put("/api/v1/organization/web/7/document-numbering")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\": \"SCH\", \"includeMonth\": false}"))
                .andExpect(status().is4xxClientError());

        verifyNoInteractions(documentNumbering);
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
