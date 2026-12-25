package org.tornotron.echno_backend.common.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.employee.EmployeeController;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.employee.dto.EmployeeLookupDto;
import org.tornotron.echno_backend.modules.access.api.AccessGrants;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;
import org.tornotron.echno_backend.modules.access.web.CurrentUserAccessController;
import org.tornotron.echno_backend.modules.access.web.CurrentUserAccessControllerWeb;

/**
 * The two calls the mobile apps lacked (#1157) answer on the un-suffixed path, through MockMvc,
 * with the web twin's response and guard: the caller's own access, and the employee picker list.
 */
@WebMvcTest({CurrentUserAccessController.class, CurrentUserAccessControllerWeb.class, EmployeeController.class})
@Import(MobileAccessAndLookupPathTest.TestSecurityConfig.class)
class MobileAccessAndLookupPathTest {

    private static final AccessSubject ALICE = new AccessSubject(7L, 1L, 11L);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean(name = "access")
    private AccessGuard guard;

    @MockitoBean
    private CurrentAccessSubject current;

    @MockitoBean
    private AccessService access;

    @MockitoBean
    private EmployeeService employeeService;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @Test
    void aMemberReadsTheirOwnAccessOnTheMobilePath() throws Exception {
        when(guard.isMember()).thenReturn(true);
        when(current.resolve()).thenReturn(Optional.of(ALICE));
        when(access.grantsFor(ALICE)).thenReturn(new AccessGrants(
                Map.of("inspections:read", EnumSet.of(AccessScope.ALL)),
                Map.of(40L, Map.of("inspections:create", EnumSet.of(AccessScope.ALL)))));

        mockMvc.perform(get("/api/v1/access/current-user-access").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationId").value(7))
                .andExpect(jsonPath("$.grants['inspections:read'][0]").value("ALL"))
                .andExpect(jsonPath("$.projectGrants['40']['inspections:create'][0]").value("ALL"));
    }

    @Test
    void aCallerWhoIsNotAMemberIsRefusedTheirAccessOnTheMobilePath() throws Exception {
        when(guard.isMember()).thenReturn(false);

        mockMvc.perform(get("/api/v1/access/current-user-access").with(jwt()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(access);
    }

    @Test
    void theWebPathStillAnswersBesideIt() throws Exception {
        when(guard.isMember()).thenReturn(true);
        when(current.resolve()).thenReturn(Optional.of(ALICE));
        when(access.grantsFor(ALICE)).thenReturn(AccessGrants.none());

        mockMvc.perform(get("/api/v1/access/web/current-user-access").with(jwt()))
                .andExpect(status().isOk());
    }

    @Test
    void aCallerWhoMayReadTheTeamGetsThePickerListOnTheMobilePath() throws Exception {
        when(guard.can("team", "read")).thenReturn(true);
        EmployeeLookupDto inspector = new EmployeeLookupDto(3L, "E-003", "Priya", "QA/QC Engineer", null, 7L);
        when(employeeService.lookupEmployees(any(), anyInt())).thenReturn(new PageImpl<>(List.of(inspector)));

        mockMvc.perform(get("/api/v1/employee/lookup").param("search", "pri").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].employeeName").value("Priya"));
    }

    @Test
    void aCallerWhoMayNotReadTheTeamIsRefusedThePickerListOnTheMobilePath() throws Exception {
        when(guard.can("team", "read")).thenReturn(false);

        mockMvc.perform(get("/api/v1/employee/lookup").with(jwt()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(employeeService);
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
