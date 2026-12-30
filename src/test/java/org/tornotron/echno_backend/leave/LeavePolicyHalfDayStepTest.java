package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeavePolicyCreationDto;
import org.tornotron.echno_backend.leave.mapper.LeavePolicyMapper;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;
import org.tornotron.echno_backend.user.UserContextService;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Creating or duplicating a policy holds its day counts to the half-day step the partial update
 * already enforces, so {@code annualQuota: 10.3} or {@code maxDaysPerRequest: 2.25} cannot enter
 * through create when PATCH refuses them.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeavePolicyHalfDayStepTest {

    private static final long TENANT = 100L;
    private static final long OTHER_TENANT = 200L;
    private static final Long USER_ID = 31L;

    @Mock private LeavePolicyRepository policyRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private UserContextService userContextService;
    @Mock private LeavePolicyMapper leavePolicyMapper;

    private LeavePolicyService service;

    @BeforeEach
    void setUp() {
        service = new LeavePolicyService(policyRepository, organizationRepository,
                employeeRepository, userContextService, leavePolicyMapper);
        TenantContext.setCurrentOrgId(TENANT);
        Organization tenant = new Organization();
        tenant.setId(TENANT);
        Organization target = new Organization();
        target.setId(OTHER_TENANT);
        when(userContextService.getCurrentUserId()).thenReturn(USER_ID);
        when(organizationRepository.findByIdAndMemberUserId(TENANT, USER_ID)).thenReturn(Optional.of(tenant));
        when(organizationRepository.findByIdAndMemberUserId(OTHER_TENANT, USER_ID)).thenReturn(Optional.of(target));
        when(policyRepository.save(any(LeavePolicy.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"annualQuota", "carryForwardLimit", "minDaysPerRequest", "maxDaysPerRequest"})
    void createRefusesADayCountOffTheHalfDayStep(String field) {
        LeavePolicyCreationDto.LeavePolicyCreationDtoBuilder payload = policy().toBuilder();
        switch (field) {
            case "annualQuota" -> payload.annualQuota(10.3);
            case "carryForwardLimit" -> payload.carryForwardLimit(2.25);
            case "minDaysPerRequest" -> payload.minDaysPerRequest(0.3);
            default -> payload.maxDaysPerRequest(2.25);
        }
        LeavePolicyCreationDto dto = payload.build();

        assertThatThrownBy(() -> service.createPolicy(dto))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining(field)
                .hasMessageContaining("half a day");
        verify(policyRepository, never()).save(any());
    }

    @Test
    void createAcceptsWholeAndHalfDays() {
        LeavePolicyCreationDto dto = policy().toBuilder()
                .annualQuota(10.5)
                .carryForwardLimit(5.0)
                .minDaysPerRequest(0.5)
                .maxDaysPerRequest(2.5)
                .build();

        assertThatCode(() -> service.createPolicy(dto)).doesNotThrowAnyException();
        verify(policyRepository).save(any(LeavePolicy.class));
    }

    @Test
    void duplicateRefusesASourceWrittenBeforeTheRuleAndSaysWhatToCorrect() {
        LeavePolicy source = source();
        source.setMaxDaysPerRequest(2.25);
        when(policyRepository.findByIdAndOrganization_Id(7L, TENANT)).thenReturn(Optional.of(source));

        assertThatThrownBy(() -> service.duplicatePolicy(7L, OTHER_TENANT))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("cannot be duplicated")
                .hasMessageContaining("maxDaysPerRequest is 2.25");
        verify(policyRepository, never()).save(any());
    }

    @Test
    void duplicateOfAWellFormedSourceStillWorks() {
        when(policyRepository.findByIdAndOrganization_Id(7L, TENANT)).thenReturn(Optional.of(source()));

        assertThatCode(() -> service.duplicatePolicy(7L, OTHER_TENANT)).doesNotThrowAnyException();
        verify(policyRepository).save(any(LeavePolicy.class));
    }

    private static LeavePolicyCreationDto policy() {
        LeavePolicyCreationDto dto = LeavePolicyCreationDto.builder()
                .leaveTypeCode("CASUAL")
                .leaveTypeName("Casual leave")
                .annualQuota(12.0)
                .build();
        return dto;
    }

    private static LeavePolicy source() {
        LeavePolicy source = new LeavePolicy();
        source.setId(7L);
        source.setLeaveTypeCode("SICK");
        source.setLeaveTypeName("Sick leave");
        source.setAnnualQuota(12.0);
        source.setCarryForwardLimit(3.0);
        source.setMaxDaysPerRequest(2.0);
        return source;
    }
}
