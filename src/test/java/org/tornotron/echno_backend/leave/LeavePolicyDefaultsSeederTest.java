package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;
import org.tornotron.echno_backend.leave.enums.LeaveApproverRole;
import org.tornotron.echno_backend.organization.Organization;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeavePolicyDefaultsSeederTest {

    @Mock private LeavePolicyRepository policyRepository;
    @Mock private TenantEntityHelper tenantEntityHelper;

    private LeavePolicyDefaultsSeeder seeder;
    private Organization organization;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(1L);
        organization = new Organization();
        organization.setId(1L);
        lenient().when(tenantEntityHelper.resolveCurrentOrganization()).thenReturn(organization);
        seeder = new LeavePolicyDefaultsSeeder(policyRepository, tenantEntityHelper,
                org.mockito.Mockito.mock(EarnedLeaveSettingsRepository.class));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void aFreshOrganization_getsCasualEarnedMaternityAndPaternity_andNoSickLeave() {
        when(policyRepository.existsByOrganizationIdAndLeaveTypeCode(eq(1L), any())).thenReturn(false);

        assertThat(seeder.seedDefaults()).isEqualTo(4);

        ArgumentCaptor<LeavePolicy> saved = ArgumentCaptor.forClass(LeavePolicy.class);
        verify(policyRepository, times(4)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(LeavePolicy::getLeaveTypeCode)
                .containsExactly("CL", "EL", "ML", "PL");
        assertThat(saved.getAllValues()).extracting(LeavePolicy::getDisplayOrder).containsExactly(0, 1, 2, 3);
        // Every default resets on 31 December: the leave year is the calendar year.
        assertThat(saved.getAllValues()).allSatisfy(p -> {
            assertThat(p.getOrganization()).isSameAs(organization);
            assertThat(p.getIsActive()).isTrue();
            assertThat(p.getLeaveYearStartMonth()).isEqualTo(1);
            assertThat(LeaveYear.of(p, 2026).start()).isEqualTo(java.time.LocalDate.of(2026, 1, 1));
            assertThat(LeaveYear.endingYear(p, java.time.LocalDate.of(2026, 12, 31))).isEqualTo(2026);
            assertThat(LeaveYear.endingYear(p, java.time.LocalDate.of(2027, 1, 1))).isEqualTo(2027);
        });

        // Casual/Sick: one type for both, 12 days a year, nothing carried. The code stays CL.
        LeavePolicy casual = saved.getAllValues().getFirst();
        assertThat(casual.getLeaveTypeName()).isEqualTo("Casual/Sick Leave");
        assertThat(casual.getDescription()).contains("illness");
        assertThat(casual.getAnnualQuota()).isEqualTo(12.0);
        assertThat(casual.getCarryForwardLimit()).isZero();
        assertThat(casual.getRequiresAttachment()).isFalse();

        // Earned keeps its accrual and is the one type that carries: no limit means the whole
        // unused balance moves into the next year.
        LeavePolicy earned = saved.getAllValues().get(1);
        assertThat(earned.getAnnualQuota()).isEqualTo(15.0);
        assertThat(earned.getAccrualMethod()).isEqualTo(AccrualMethod.MONTHLY);
        assertThat(earned.getCarryForwardLimit()).isNull();
        // Carried Earned Leave does not expire unless the organization sets an expiry.
        assertThat(earned.getCarryForwardExpiryMonths()).isNull();
        assertThat(earned.getRequiresAttachment()).isFalse();

        LeavePolicy maternity = saved.getAllValues().get(2);
        LeavePolicy paternity = saved.getAllValues().get(3);
        assertThat(maternity.getAnnualQuota()).isEqualTo(182.0);
        assertThat(maternity.getApplicableGenders()).isEqualTo("FEMALE");
        assertThat(paternity.getLeaveTypeName()).isEqualTo("Paternity Leave");
        assertThat(paternity.getAnnualQuota()).isEqualTo(7.0);
        assertThat(paternity.getApplicableGenders()).isEqualTo("MALE");
        assertThat(paternity.getApproverRole()).isEqualTo(LeaveApproverRole.REPORTING_MANAGER);
        // Proof is required for both, for every request whatever its length, and neither carries.
        assertThat(List.of(maternity, paternity)).allSatisfy(p -> {
            assertThat(p.getRequiresAttachment()).isTrue();
            assertThat(p.getAttachmentRequiredAfterDays()).isNull();
            assertThat(p.getSupportingDocumentNote()).isNotBlank();
            assertThat(p.getAccrualMethod()).isEqualTo(AccrualMethod.IN_FULL_ON_QUALIFYING);
            assertThat(p.getCarryForwardLimit()).isZero();
        });
    }

    @Test
    void onlyEarnedLeaveIsLeftToCarry() {
        // The carry rule is the limit on each policy, never the code: Earned is the only default
        // without a zero limit.
        assertThat(LeavePolicyDefaultsSeeder.defaults())
                .filteredOn(p -> p.getCarryForwardLimit() == null || p.getCarryForwardLimit() > 0)
                .extracting(LeavePolicy::getLeaveTypeCode)
                .containsExactly("EL");
    }

    @Test
    void aTypeTheOrganizationAlreadyHolds_isLeftAlone() {
        when(policyRepository.existsByOrganizationIdAndLeaveTypeCode(eq(1L), any())).thenReturn(true);
        when(policyRepository.existsByOrganizationIdAndLeaveTypeCode(1L, "PL")).thenReturn(false);

        assertThat(seeder.seedDefaults()).isEqualTo(1);

        ArgumentCaptor<LeavePolicy> saved = ArgumentCaptor.forClass(LeavePolicy.class);
        verify(policyRepository).save(saved.capture());
        assertThat(saved.getValue().getLeaveTypeCode()).isEqualTo("PL");
    }
}
