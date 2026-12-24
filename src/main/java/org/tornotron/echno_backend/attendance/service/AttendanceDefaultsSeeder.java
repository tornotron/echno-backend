package org.tornotron.echno_backend.attendance.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.organization.Organization;

import java.time.LocalTime;

/**
 * The attendance setup a freshly created organization starts with: a "General Shift" and the
 * organization-wide attendance settings, with that shift as their default.
 *
 * <p>Without settings every check-in is refused ({@link AttendanceSettingsService#resolveEffectiveSettings}
 * finds neither project nor organization settings), and without a shift a check-in by an employee who
 * has none of their own is refused too ({@link EffectiveShift}). A new organization therefore could not
 * mark any attendance until an administrator had found both screens. These defaults are a starting
 * point an administrator edits on the attendance settings screen: the settings take the entity's
 * declared defaults (two check-in cycles so a lunch break can be recorded, a photo on check-in, the
 * position required, a 100 m site radius, self-correction with approval), and the shift is a 9 to 6
 * day with an hour's lunch.
 *
 * <p>Idempotent: an organization that already holds attendance settings of any kind, for itself or
 * for a project, is left alone, so a deliberate setup never gains defaults it did not ask for. A shift
 * of the default name is reused rather than duplicated.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceDefaultsSeeder {

    public static final String DEFAULT_SHIFT_NAME = "General Shift";
    public static final String DEFAULT_SETTINGS_NAME = "Organization default";

    private final AttendanceSettingsRepository settingsRepository;
    private final ShiftTimingRepository shiftTimingRepository;
    private final TenantEntityHelper tenantEntityHelper;

    /**
     * Seeds the default shift and organization-wide settings for the current organization, unless it
     * already has attendance settings.
     *
     * @return Whether anything was created.
     */
    @Transactional
    public boolean seedDefaults() {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (settingsRepository.existsByOrganizationId(organizationId)) {
            return false;
        }
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        ShiftTiming shift = shiftTimingRepository.findByShiftNameAndOrganizationId(DEFAULT_SHIFT_NAME, organizationId)
                .orElseGet(() -> shiftTimingRepository.save(defaultShift(organization)));
        settingsRepository.save(defaultSettings(organization, shift));
        log.info("Seeded the default attendance settings and shift for organization {}", organizationId);
        return true;
    }

    /** 09:00 to 18:00 with lunch from 13:00 to 14:00; grace, full, half and overtime hours as the entity declares. */
    static ShiftTiming defaultShift(Organization organization) {
        return ShiftTiming.builder()
                .shiftName(DEFAULT_SHIFT_NAME)
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(18, 0))
                .lunchBreakStart(LocalTime.of(13, 0))
                .lunchBreakEnd(LocalTime.of(14, 0))
                .organization(organization)
                .build();
    }

    /** Organization-wide (no project), active, with the entity's declared defaults and [shift] as the default shift. */
    static AttendanceSettings defaultSettings(Organization organization, ShiftTiming shift) {
        return AttendanceSettings.builder()
                .organization(organization)
                .projectId(null)
                .settingName(DEFAULT_SETTINGS_NAME)
                .defaultShiftTiming(shift)
                .build();
    }
}
