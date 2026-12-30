package org.tornotron.echno_backend.employee;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.tornotron.echno_backend.common.identity.link.EchnoJwtAuthentication;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What a colleague's employee record says about their pay, and to whom.
 *
 * <p>{@code EmployeeDto} carries salary, date of birth, address and phone number, and the
 * directory reads are open to {@code project-manager}, so every project manager read all four of
 * a colleague. Three of the four earn their place on a construction site: somebody has to reach a
 * person, arrange transport, or know that a job has an age floor. Pay does not. The PATCH beside
 * these reads sets pay for a holder of {@code team:edit} over every employee's record, which the
 * system admin and HR admin hold from their starting grants. So pay is shown to exactly the people
 * who may change it, plus the person whose pay it is, and an old role name on the token counts for
 * nothing.
 *
 * <p>The decision is enforced on the type rather than on the endpoint, so these tests are about a
 * response body and not about a 403. Every read below is admitted; what varies is whether the
 * body carries {@code salary}.
 *
 * <p>The mocked {@code @access} bean opens the door. The visibility decision asks the
 * {@code teamAccess} bean whether the caller holds {@code team:edit} across the organization, through
 * the request's application context, under the real {@code TenantContext} that {@code TenantFilter}
 * sets from the JWT. Each persona below answers that question the way the matrix would for its
 * role.
 */
@WebMvcTest(EmployeeControllerWeb.class)
@Import(EmployeeSalaryVisibilityTest.TestSecurityConfig.class)
class EmployeeSalaryVisibilityTest {

    private static final long ORG = 100L;
    private static final long COLLEAGUE = 42L;
    private static final double PAY = 65000.0;

    /** The Echno user every request below is made as. */
    private static final Long CALLER = 7L;

    /** The Echno user on the record being read, so the record is somebody else's. */
    private static final Long SOMEONE_ELSE = 8L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmployeeService employeeService;

    // Named to match the @orgSecurity bean the @PreAuthorize SpEL references.
    @MockitoBean(name = "orgSecurity")
    private OrganizationSecurityService orgSecurity;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean(name = "teamAccess")
    private TeamAccess teamAccess;

    // Satisfies RPTExchangeFilter, a custom filter the web slice loads; unused here because
    // .with(jwt(...)) sets the authentication directly.
    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @BeforeEach
    void admitEveryRead() {
        // TenantFilter infers this from the membership authority on the JWT when the slice loads
        // it. Set here as well so the visibility decision has a tenant to read either way; the
        // filter's own finally clears it after every request that reaches the filter.
        TenantContext.setCurrentOrgId(ORG);
        TeamPersonas.personnelAdmin(access, teamAccess);
        // Every read is admitted, but only a persona that sets pay answers yes to this.
        when(teamAccess.acrossOrganization("edit")).thenReturn(false);
        when(employeeService.displayAnEmployee(COLLEAGUE)).thenReturn(recordOf(SOMEONE_ELSE));
        when(employeeService.displayAllEmployees(anyInt(), anyInt(), any(), any(), any()))
                .thenReturn(page(recordOf(SOMEONE_ELSE)));
    }

    /**
     * TenantContext is a ThreadLocal and MockMvc runs on the test thread. TenantFilter clears it
     * in a finally, but a test that never reaches the filter would otherwise leave a scope behind
     * for the next one.
     */
    @AfterEach
    void clearTenantScope() {
        TenantContext.clear();
    }

    @Test
    void salaryIsWithheldFromAProjectManagerReadingTheDirectory() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web").with(projectManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].salary").doesNotHaveJsonPath());
    }

    @Test
    void salaryIsWithheldFromAProjectManagerReadingOneColleague() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(projectManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").doesNotHaveJsonPath());
    }

    @Test
    void salaryIsShownToASystemAdmin() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(systemAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").value(PAY));
    }

    /** hr-admin may set the salary through the PATCH beside this read, so it may read it back. */
    @Test
    void salaryIsShownToAnHrAdmin() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(hrAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").value(PAY));
    }

    /**
     * A person reads their own pay whatever role they hold. Without this the self branch on this
     * read, added in #710 so somebody could read back the record they may edit, would hand them a
     * record with their own pay cut out of it.
     */
    @Test
    void salaryIsShownOnTheCallersOwnRecord() throws Exception {
        when(employeeService.displayAnEmployee(COLLEAGUE)).thenReturn(recordOf(CALLER));

        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(plainMember()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").value(PAY));
    }

    // The three fields that stay. Asserted one per test: chaining them would report a failure by
    // describing the whole response, and what is being pinned is a separate decision per field.

    @Test
    void aProjectManagerStillReadsAColleaguesPhoneNumber() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(projectManager()))
                .andExpect(jsonPath("$.phoneNumber").value("9847012345"));
    }

    @Test
    void aProjectManagerStillReadsAColleaguesAddress() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(projectManager()))
                .andExpect(jsonPath("$.address").value("45 Anna Nagar, Chennai"));
    }

    @Test
    void aProjectManagerStillReadsAColleaguesDateOfBirth() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(projectManager()))
                .andExpect(jsonPath("$.dateOfBirth").exists());
    }

    /**
     * A custom role given team:edit over everyone sets pay through the PATCH, so it reads pay too: the
     * edit form must not show such a person an empty salary that a save would then clear.
     */
    @Test
    void salaryIsShownToACustomRoleThatSetsPay() throws Exception {
        setsPay();

        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(plainMember()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").value(PAY));
    }

    /** An old role name on the token decides nothing once the matrix says no. */
    @Test
    void anOldRoleNameAloneNoLongerShowsSalary() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE)
                        .with(caller("ORG_MEMBER_" + ORG, "ORG_" + ORG + "_ROLE_hr-admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salary").doesNotHaveJsonPath());
    }

    /** A page of records asks the matrix once, not once per record. */
    @Test
    void aDirectoryPageAsksOnce() throws Exception {
        when(employeeService.displayAllEmployees(anyInt(), anyInt(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(recordOf(SOMEONE_ELSE), recordOf(SOMEONE_ELSE), recordOf(9L))));
        setsPay();

        mockMvc.perform(get("/api/v1/employee/web").with(systemAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[2].salary").value(PAY));
        verify(teamAccess, times(1)).acrossOrganization("edit");
    }

    /** The internal identifier the visibility decision reads must not reach a client. */
    @Test
    void theSubjectTheDecisionReadsIsNotPublished() throws Exception {
        mockMvc.perform(get("/api/v1/employee/web/" + COLLEAGUE).with(systemAdmin()))
                .andExpect(jsonPath("$.userId").doesNotHaveJsonPath());
    }

    private static EmployeeDto recordOf(Long owner) {
        EmployeeDto dto = EmployeeDto.builder()
                .id(COLLEAGUE)
                .employeeName("Ravi Kumar")
                .salary(PAY)
                .phoneNumber("9847012345")
                .address("45 Anna Nagar, Chennai")
                .dateOfBirth(LocalDateTime.of(1994, 3, 22, 0, 0))
                .userId(owner)
                .build();
        return dto;
    }

    private static Page<EmployeeDto> page(EmployeeDto dto) {
        return new PageImpl<>(List.of(dto));
    }

    private RequestPostProcessor projectManager() {
        return caller("ORG_MEMBER_" + ORG, "ORG_" + ORG + "_ROLE_project-manager");
    }

    private RequestPostProcessor systemAdmin() {
        setsPay();
        return caller("ORG_MEMBER_" + ORG, "ORG_" + ORG + "_ROLE_system-admin");
    }

    private RequestPostProcessor hrAdmin() {
        setsPay();
        return caller("ORG_MEMBER_" + ORG, "ORG_" + ORG + "_ROLE_hr-admin");
    }

    /** What the matrix answers for a holder of team:edit over everyone. */
    private void setsPay() {
        when(teamAccess.acrossOrganization("edit")).thenReturn(true);
    }

    private static RequestPostProcessor plainMember() {
        return caller("ORG_MEMBER_" + ORG);
    }

    /**
     * A caller carrying the membership authority TenantFilter infers the tenant from, so the
     * request runs with a real organization scope rather than none.
     */
    private static RequestPostProcessor caller(String... authorities) {
        Jwt token = Jwt.withTokenValue("t").header("alg", "RS256").subject("kc-caller")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return authentication(new EchnoJwtAuthentication(token,
                Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList(), "kc-caller", CALLER));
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
