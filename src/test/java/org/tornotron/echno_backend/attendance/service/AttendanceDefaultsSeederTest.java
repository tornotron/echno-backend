package org.tornotron.echno_backend.attendance.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.organization.Organization;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AttendanceDefaultsSeederTest {

    @Mock private AttendanceSettingsRepository settingsRepository;
    @Mock private ShiftTimingRepository shiftTimingRepository;
    @Mock private TenantEntityHelper tenantEntityHelper;

    private AttendanceDefaultsSeeder seeder;
    private Organization organization;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(1L);
        organization = new Organization();
        organization.setId(1L);
        seeder = new AttendanceDefaultsSeeder(settingsRepository, shiftTimingRepository, tenantEntityHelper);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void aFreshOrganization_getsTheGeneralShift_andOrganizationWideSettingsUsingIt() {
        when(settingsRepository.existsByOrganizationId(1L)).thenReturn(false);
        when(tenantEntityHelper.resolveCurrentOrganization()).thenReturn(organization);
        when(shiftTimingRepository.findByShiftNameAndOrganizationId(AttendanceDefaultsSeeder.DEFAULT_SHIFT_NAME, 1L))
                .thenReturn(Optional.empty());
        when(shiftTimingRepository.save(any(ShiftTiming.class))).thenAnswer(call -> call.getArgument(0));

        assertThat(seeder.seedDefaults()).isTrue();

        ArgumentCaptor<ShiftTiming> shift = ArgumentCaptor.forClass(ShiftTiming.class);
        verify(shiftTimingRepository).save(shift.capture());
        assertThat(shift.getValue().getStartTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(shift.getValue().getEndTime()).isEqualTo(LocalTime.of(18, 0));
        assertThat(shift.getValue().getLunchBreakStart()).isEqualTo(LocalTime.of(13, 0));
        assertThat(shift.getValue().getLunchBreakEnd()).isEqualTo(LocalTime.of(14, 0));
        assertThat(shift.getValue().getMinimumWorkHours()).isEqualByComparingTo(BigDecimal.valueOf(8));
        assertThat(shift.getValue().getOrganization()).isSameAs(organization);

        ArgumentCaptor<AttendanceSettings> settings = ArgumentCaptor.forClass(AttendanceSettings.class);
        verify(settingsRepository).save(settings.capture());
        AttendanceSettings saved = settings.getValue();
        assertThat(saved.getProjectId()).isNull();
        assertThat(saved.getIsActive()).isTrue();
        assertThat(saved.getDefaultShiftTiming()).isSameAs(shift.getValue());
        // Two cycles, so the lunch break can be recorded between check-in and check-out.
        assertThat(saved.getCheckInOutCycles()).isEqualTo(2);
        assertThat(saved.getPhotoRequiredOnCheckIn()).isTrue();
        assertThat(saved.getGeolocationRequired()).isTrue();
        assertThat(saved.getAllowSelfRegularization()).isTrue();
        assertThat(saved.getOrganization()).isSameAs(organization);
    }

    @Test
    void aShiftOfTheDefaultName_isReused() {
        ShiftTiming existing = AttendanceDefaultsSeeder.defaultShift(organization);
        when(settingsRepository.existsByOrganizationId(1L)).thenReturn(false);
        when(tenantEntityHelper.resolveCurrentOrganization()).thenReturn(organization);
        when(shiftTimingRepository.findByShiftNameAndOrganizationId(AttendanceDefaultsSeeder.DEFAULT_SHIFT_NAME, 1L))
                .thenReturn(Optional.of(existing));

        assertThat(seeder.seedDefaults()).isTrue();

        verify(shiftTimingRepository, never()).save(any());
        ArgumentCaptor<AttendanceSettings> settings = ArgumentCaptor.forClass(AttendanceSettings.class);
        verify(settingsRepository).save(settings.capture());
        assertThat(settings.getValue().getDefaultShiftTiming()).isSameAs(existing);
    }

    @Test
    void anOrganizationWithAnySettings_isLeftAlone() {
        when(settingsRepository.existsByOrganizationId(1L)).thenReturn(true);

        assertThat(seeder.seedDefaults()).isFalse();

        verify(settingsRepository, never()).save(any());
        verifyNoInteractions(shiftTimingRepository, tenantEntityHelper);
    }
}
