package org.tornotron.echno_backend.attendance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.attendance.dto.AttendanceStatsDto;
import org.tornotron.echno_backend.attendance.enums.ApprovalStatus;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.TeamAccess;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

import java.time.LocalDate;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The attendance figures (#1273) are guarded exactly as the project listing they summarise, on both
 * twins: team read across the organization. A member who may read only their own records, or who
 * holds other team permissions, is refused. Which records are counted is in
 * {@code AttendanceStatsIT}.
 */
@WebMvcTest({AttendanceController.class, AttendanceControllerWeb.class})
@Import(AttendanceStatsEndpointAuthzTest.TestSecurityConfig.class)
class AttendanceStatsEndpointAuthzTest {

    private static final String QUERY = "?projectId=7&date=2026-09-03";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AttendanceService attendanceService;

    @MockitoBean
    private JsonPartBinder jsonPartBinder;

    @MockitoBean(name = "orgSecurity")
    private OrganizationSecurityService orgSecurity;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean(name = "teamAccess")
    private TeamAccess teamAccess;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @ParameterizedTest(name = "{0}/stats")
    @ValueSource(strings = {"/api/v1/attendance", "/api/v1/attendance/web"})
    void aCallerWhoMayReadTheListingGetsTheFigures(String prefix) throws Exception {
        when(access.can("team", "read")).thenReturn(true);
        when(teamAccess.acrossOrganization("read")).thenReturn(true);
        when(attendanceService.getAttendanceStatsByProject(any(), any(), any(), any(), any()))
                .thenReturn(new AttendanceStatsDto(60, Map.of("PRESENT", 60L), 60, 0, 8.0, 100.0));

        mockMvc.perform(get(prefix + "/stats" + QUERY + "&approvalStatus=PENDING&requiresApproval=true&search=ra")
                        .with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(60))
                .andExpect(jsonPath("$.present").value(60))
                .andExpect(jsonPath("$.attendanceRate").value(100.0));

        verify(attendanceService).getAttendanceStatsByProject(
                7L, LocalDate.of(2026, 9, 3), ApprovalStatus.PENDING, true, "ra");
    }

    @ParameterizedTest(name = "{0}/stats")
    @ValueSource(strings = {"/api/v1/attendance", "/api/v1/attendance/web"})
    void aMemberLimitedToTheirOwnRecordsIsRefused(String prefix) throws Exception {
        when(access.can("team", "read")).thenReturn(true);
        when(access.can("team", "create")).thenReturn(true);
        when(teamAccess.acrossOrganization("read")).thenReturn(false);
        when(teamAccess.allowsFor(any(), any())).thenReturn(true);

        mockMvc.perform(get(prefix + "/stats" + QUERY).with(jwt())).andExpect(status().isForbidden());

        verifyNoInteractions(attendanceService);
    }

    @ParameterizedTest(name = "{0}/stats")
    @ValueSource(strings = {"/api/v1/attendance", "/api/v1/attendance/web"})
    void aCallerWithoutTeamReadIsRefused(String prefix) throws Exception {
        when(access.can("team", "create")).thenReturn(true);
        when(access.can("team", "approve")).thenReturn(true);
        when(teamAccess.acrossOrganization(any())).thenReturn(true);

        mockMvc.perform(get(prefix + "/stats" + QUERY).with(jwt())).andExpect(status().isForbidden());

        verifyNoInteractions(attendanceService);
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
