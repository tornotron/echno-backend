package org.tornotron.echno_backend.attendance.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.AttendanceSettings;
import org.tornotron.echno_backend.attendance.AttendanceSettingsRepository;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.attendance.dto.AttendanceSettingsCreationDto;
import org.tornotron.echno_backend.attendance.dto.AttendanceSettingsDto;
import org.tornotron.echno_backend.attendance.dto.AttendanceSettingsPatchDto;
import org.tornotron.echno_backend.attendance.mapper.AttendanceSettingsMapper;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class AttendanceSettingsService {

    private final AttendanceSettingsRepository settingsRepository;
    private final ShiftTimingRepository shiftTimingRepository;
    private final OrganizationRepository organizationRepository;
    private final AttendanceSettingsMapper settingsMapper;

    public AttendanceSettingsService(AttendanceSettingsRepository settingsRepository,
                                     ShiftTimingRepository shiftTimingRepository,
                                     OrganizationRepository organizationRepository,
                                     AttendanceSettingsMapper settingsMapper) {
        this.settingsRepository = settingsRepository;
        this.shiftTimingRepository = shiftTimingRepository;
        this.organizationRepository = organizationRepository;
        this.settingsMapper = settingsMapper;
    }

    /**
     * Resolves the effective settings for a given project.
     * Falls back to org-wide defaults if no project-specific config exists.
     */
    public AttendanceSettings resolveEffectiveSettings(Long orgId, Long projectId) {
        return settingsRepository
                .findByOrganizationIdAndProjectIdAndIsActiveTrue(orgId, projectId)
                .orElseGet(() -> settingsRepository
                        .findByOrganizationIdAndProjectIdIsNullAndIsActiveTrue(orgId)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "No attendance settings are configured for organization " + orgId
                                        + " and no org-wide default exists")));
    }

    /**
     * The default shift named in the organization-wide settings, the last fallback before a day is
     * refused for want of a shift. Project settings are returned whole by
     * {@link #resolveEffectiveSettings}, so those that name no default shift would otherwise hide
     * this one.
     *
     * @param orgId The organization whose settings are read.
     * @return The shift, or {@code null} when there are no organization-wide settings or they name none.
     */
    public ShiftTiming organizationDefaultShift(Long orgId) {
        return settingsRepository
                .findByOrganizationIdAndProjectIdIsNullAndIsActiveTrue(orgId)
                .map(AttendanceSettings::getDefaultShiftTiming)
                .orElse(null);
    }

    @Transactional
    public AttendanceSettingsDto createSettings(AttendanceSettingsCreationDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();
        Organization org = organizationRepository.findById(orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + orgId + " was not found"));

        ShiftTiming shift = null;
        if (dto.defaultShiftTimingId() != null) {
            shift = shiftTimingRepository.findByIdAndOrganization_Id(dto.defaultShiftTimingId(),TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Shift timing with ID " + dto.defaultShiftTimingId() + " was not found in this organization"));
        }

        AttendanceSettings settings = AttendanceSettings.builder()
                .organization(org)
                .projectId(dto.projectId())
                .settingName(dto.settingName())
                .checkInOutCycles(dto.checkInOutCycles())
                .photoRequiredOnCheckIn(dto.photoRequiredOnCheckIn())
                .photoRequiredOnCheckOut(dto.photoRequiredOnCheckOut())
                .geolocationRequired(dto.geolocationRequired())
                .geofenceRadiusMeters(dto.geofenceRadiusMeters())
                .movementTrackingEnabled(dto.movementTrackingEnabled())
                .movementPhotoRequired(dto.movementPhotoRequired())
                .movementGeolocationRequired(dto.movementGeolocationRequired())
                .autoMarkAbsentEnabled(Boolean.TRUE.equals(dto.autoMarkAbsentEnabled()))
                .autoMarkAbsentAfterHours(dto.autoMarkAbsentAfterHours())
                .allowSelfRegularization(dto.allowSelfRegularization())
                .regularizationApprovalRequired(dto.regularizationApprovalRequired())
                .maxRegularizationDaysPerMonth(dto.maxRegularizationDaysPerMonth())
                .defaultShiftTiming(shift)
                .isActive(true)
                .build();

        return settingsMapper.toDto(settingsRepository.save(settings));
    }

    @Transactional(readOnly = true)
    public AttendanceSettingsDto getOrgSettings() {
        AttendanceSettings settings = settingsRepository
                .findByOrganizationIdAndProjectIdIsNullAndIsActiveTrue(TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No org-wide attendance settings are configured for this organization"));
        return settingsMapper.toDto(settings);
    }

    @Transactional(readOnly = true)
    public AttendanceSettingsDto getProjectSettings(Long projectId) {
        AttendanceSettings settings = resolveEffectiveSettings(TenantContext.getCurrentOrgId(), projectId);
        return settingsMapper.toDto(settings);
    }

    @Transactional(readOnly = true)
    public List<AttendanceSettingsDto> getAllSettings() {
        return settingsRepository.findByOrganizationIdAndIsActiveTrue(TenantContext.getCurrentOrgId())
                .stream()
                .map(settingsMapper::toDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public AttendanceSettingsDto updateSettings(Long id, AttendanceSettingsPatchDto dto) {
        AttendanceSettings settings = settingsRepository.findByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Attendance settings with ID " + id + " were not found"));

        if (dto.settingName() != null) settings.setSettingName(dto.settingName());
        if (dto.checkInOutCycles() != null) settings.setCheckInOutCycles(dto.checkInOutCycles());
        if (dto.photoRequiredOnCheckIn() != null) settings.setPhotoRequiredOnCheckIn(dto.photoRequiredOnCheckIn());
        if (dto.photoRequiredOnCheckOut() != null) settings.setPhotoRequiredOnCheckOut(dto.photoRequiredOnCheckOut());
        if (dto.geolocationRequired() != null) settings.setGeolocationRequired(dto.geolocationRequired());
        if (dto.geofenceRadiusMeters() != null) settings.setGeofenceRadiusMeters(dto.geofenceRadiusMeters());
        if (dto.movementTrackingEnabled() != null) settings.setMovementTrackingEnabled(dto.movementTrackingEnabled());
        if (dto.movementPhotoRequired() != null) settings.setMovementPhotoRequired(dto.movementPhotoRequired());
        if (dto.movementGeolocationRequired() != null) settings.setMovementGeolocationRequired(dto.movementGeolocationRequired());
        if (dto.autoMarkAbsentEnabled() != null) settings.setAutoMarkAbsentEnabled(dto.autoMarkAbsentEnabled());
        if (dto.autoMarkAbsentAfterHours() != null) settings.setAutoMarkAbsentAfterHours(dto.autoMarkAbsentAfterHours());
        if (dto.allowSelfRegularization() != null) settings.setAllowSelfRegularization(dto.allowSelfRegularization());
        if (dto.regularizationApprovalRequired() != null) settings.setRegularizationApprovalRequired(dto.regularizationApprovalRequired());
        if (dto.maxRegularizationDaysPerMonth() != null) settings.setMaxRegularizationDaysPerMonth(dto.maxRegularizationDaysPerMonth());

        if (dto.defaultShiftTimingId() != null) {
            ShiftTiming shift = shiftTimingRepository.findByIdAndOrganization_Id(dto.defaultShiftTimingId(),TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Shift timing with ID " + dto.defaultShiftTimingId() + " was not found in this organization"));
            settings.setDefaultShiftTiming(shift);
        }

        return settingsMapper.toDto(settingsRepository.save(settings));
    }

    @Transactional
    public void deactivateSettings(Long id) {
        AttendanceSettings settings = settingsRepository.findByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Attendance settings with ID " + id + " were not found"));
        settings.setIsActive(false);
        settingsRepository.save(settings);
    }
}
