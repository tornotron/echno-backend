package org.tornotron.echno_backend.wbs;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;
import org.tornotron.echno_backend.wbs.dto.WbsImportPreviewDto;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

/**
 * The schedule's guards on both twins, at the slice: reads need wbs:read, which every member holds
 * through the baseline, and each change needs the wbs action it makes, which only the system admin
 * and the project manager hold. That each role holds exactly what it did is
 * {@code WbsAccessEquivalenceIT}'s to show. Before work progress
 * inspection every endpoint here was the system admin's alone.
 */
@WebMvcTest({WbsElementController.class, WbsElementControllerWeb.class})
@Import(WbsElementControllerAuthzTest.TestSecurityConfig.class)
class WbsElementControllerAuthzTest {

    private static final String MOBILE = "/api/v1/project/5/wbs";
    private static final String WEB = "/api/v1/project/5/wbs/web";
    private static final String CREATE = "{\"wbsCode\":\"1.1\",\"title\":\"Footings\"}";
    private static final String LINK = "{\"predecessorId\":1,\"successorId\":2}";
    private static final MockMultipartFile SHEET = new MockMultipartFile("file", "wbs.xlsx",
            "application/octet-stream", new byte[]{1});

    @Autowired
    private MockMvc mockMvc;

    // Named to match the @access bean the @PreAuthorize SpEL references.
    @MockitoBean(name = "access")
    private AccessGuard access;

    /** The baseline's WBS action: every member reads the schedule. */
    private static final String[] MEMBER = {"wbs:read"};
    /** The system admin's and project manager's: the baseline plus every change. */
    private static final String[] PAIR = {"wbs:read", "wbs:create", "wbs:edit", "wbs:delete"};

    /** Stubs {@code @access} to allow exactly these area:action keys; every other check answers false. */
    private void holds(String... permissions) {
        for (String permission : permissions) {
            String[] parts = permission.split(":");
            when(access.can(parts[0], parts[1])).thenReturn(true);
            when(access.canOn(any(), eq(parts[0]), eq(parts[1]))).thenReturn(true);
        }
    }

    @MockitoBean
    private WbsElementService service;

    @MockitoBean
    private WbsImportService importService;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    // The controllers log the created element's id and the batch size, so the mocked service
    // hands back an empty element and an empty batch rather than null.
    @BeforeEach
    void stubCreates() {
        when(service.createWbsElement(any(), any())).thenReturn(WbsElementDto.builder().build());
        when(service.bulkCreateWbsElements(any(), any())).thenReturn(List.of());
        when(importService.importSheet(any(), any()))
                .thenReturn(new WbsImportPreviewDto(null, List.of(), List.of(), 0, 0, 0, 0, true));
    }

    static Stream<Arguments> reads() {
        return twins(Stream.of(
                Arguments.of("tree", (Endpoint) prefix -> get(prefix + "/tree")),
                Arguments.of("list", (Endpoint) prefix -> get(prefix)),
                Arguments.of("get", (Endpoint) prefix -> get(prefix + "/9")),
                Arguments.of("leaves", (Endpoint) prefix -> get(prefix + "/leaves")),
                Arguments.of("schedule", (Endpoint) prefix -> get(prefix + "/schedule"))));
    }

    static Stream<Arguments> writes() {
        return twins(Stream.of(
                Arguments.of("create", (Endpoint) prefix -> json(post(prefix), CREATE)),
                Arguments.of("bulk", (Endpoint) prefix -> json(post(prefix + "/bulk"), "{\"elements\":[]}")),
                Arguments.of("update", (Endpoint) prefix -> json(put(prefix + "/9"), "{\"title\":\"Footings\"}")),
                Arguments.of("delete", (Endpoint) prefix -> delete(prefix + "/9")),
                Arguments.of("move", (Endpoint) prefix -> json(post(prefix + "/9/move"), "{}")),
                Arguments.of("recalculate", (Endpoint) prefix -> post(prefix + "/9/recalculate")),
                Arguments.of("addDependency", (Endpoint) prefix -> json(post(prefix + "/dependencies"), LINK)),
                Arguments.of("removeDependency", (Endpoint) prefix -> delete(prefix + "/dependencies/3")),
                Arguments.of("previewImport", (Endpoint) prefix -> multipart(prefix + "/import/preview").file(SHEET)),
                Arguments.of("import", (Endpoint) prefix -> multipart(prefix + "/import").file(SHEET))));
    }

    @ParameterizedTest(name = "{0} on {1}")
    @MethodSource("reads")
    void aReadIsForbiddenForANonMember(String name, String prefix, Endpoint endpoint) throws Exception {
        holds();
        mockMvc.perform(endpoint.on(prefix).with(memberOfOrgSeven())).andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "{0} on {1}")
    @MethodSource("reads")
    void aReadIsOkForAMember(String name, String prefix, Endpoint endpoint) throws Exception {
        holds(MEMBER);
        mockMvc.perform(endpoint.on(prefix).with(memberOfOrgSeven())).andExpect(status().is2xxSuccessful());
    }

    @ParameterizedTest(name = "{0} on {1}")
    @MethodSource("writes")
    void aWriteIsForbiddenForAMemberWithoutTheRole(String name, String prefix, Endpoint endpoint) throws Exception {
        holds(MEMBER);
        mockMvc.perform(endpoint.on(prefix).with(memberOfOrgSeven())).andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "{0} on {1}")
    @MethodSource("writes")
    void aWriteIsAllowedForTheRole(String name, String prefix, Endpoint endpoint) throws Exception {
        holds(PAIR);
        mockMvc.perform(endpoint.on(prefix).with(memberOfOrgSeven())).andExpect(status().is2xxSuccessful());
    }

    private static Stream<Arguments> twins(Stream<Arguments> endpoints) {
        return endpoints.flatMap(args -> Stream.of(
                Arguments.of(args.get()[0], MOBILE, args.get()[1]),
                Arguments.of(args.get()[0], WEB, args.get()[1])));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static RequestPostProcessor memberOfOrgSeven() {
        return jwt().authorities(new SimpleGrantedAuthority("ORG_MEMBER_7"));
    }

    @FunctionalInterface
    interface Endpoint {
        MockHttpServletRequestBuilder on(String prefix);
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
