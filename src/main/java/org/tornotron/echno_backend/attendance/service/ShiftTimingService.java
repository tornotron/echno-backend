package org.tornotron.echno_backend.attendance.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.attendance.ShiftTiming;
import org.tornotron.echno_backend.attendance.ShiftTimingRepository;
import org.tornotron.echno_backend.attendance.dto.ShiftTimingCreationDto;
import org.tornotron.echno_backend.attendance.dto.ShiftTimingDto;
import org.tornotron.echno_backend.attendance.dto.ShiftTimingPatchDto;
import org.tornotron.echno_backend.attendance.mapper.ShiftTimingMapper;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.OrganizationRepository;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class ShiftTimingService {

    private final ShiftTimingRepository shiftTimingRepository;
    private final OrganizationRepository organizationRepository;
    private final ShiftTimingMapper shiftTimingMapper;

    public ShiftTimingService(ShiftTimingRepository shiftTimingRepository,
                              OrganizationRepository organizationRepository,
                              ShiftTimingMapper shiftTimingMapper) {
        this.shiftTimingRepository = shiftTimingRepository;
        this.organizationRepository = organizationRepository;
        this.shiftTimingMapper = shiftTimingMapper;
    }

    @Transactional
    public ShiftTimingDto createShiftTiming(ShiftTimingCreationDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();
        Organization org = organizationRepository.findById(orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + orgId + " was not found"));

        ShiftTiming shiftTiming = ShiftTiming.builder()
                .shiftName(dto.shiftName())
                .startTime(dto.startTime())
                .endTime(dto.endTime())
                .lunchBreakStart(dto.lunchBreakStart())
                .lunchBreakEnd(dto.lunchBreakEnd())
                .gracePeriodMinutes(dto.gracePeriodMinutes())
                .minimumWorkHours(dto.minimumWorkHours())
                .halfDayWorkHours(dto.halfDayWorkHours())
                .overtimeThreshold(dto.overtimeThreshold())
                .organization(org)
                .build();

        return shiftTimingMapper.toDto(shiftTimingRepository.save(shiftTiming));
    }

    @Transactional(readOnly = true)
    public List<ShiftTimingDto> getAllShiftTimings() {
        return shiftTimingRepository.findByOrganizationId(TenantContext.getCurrentOrgId())
                .stream()
                .map(shiftTimingMapper::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public ShiftTimingDto getShiftTimingById(Long id) {
        ShiftTiming shiftTiming = shiftTimingRepository.findByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Shift timing with ID " + id + " was not found in this organization"));
        return shiftTimingMapper.toDto(shiftTiming);
    }

    @Transactional
    public ShiftTimingDto updateShiftTiming(Long id, ShiftTimingPatchDto dto) {
        ShiftTiming shiftTiming = shiftTimingRepository.findByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Shift timing with ID " + id + " was not found in this organization"));

        if (dto.shiftName() != null) shiftTiming.setShiftName(dto.shiftName());
        if (dto.startTime() != null) shiftTiming.setStartTime(dto.startTime());
        if (dto.endTime() != null) shiftTiming.setEndTime(dto.endTime());
        if (dto.lunchBreakStart() != null) shiftTiming.setLunchBreakStart(dto.lunchBreakStart());
        if (dto.lunchBreakEnd() != null) shiftTiming.setLunchBreakEnd(dto.lunchBreakEnd());
        if (dto.gracePeriodMinutes() != null) shiftTiming.setGracePeriodMinutes(dto.gracePeriodMinutes());
        if (dto.minimumWorkHours() != null) shiftTiming.setMinimumWorkHours(dto.minimumWorkHours());
        if (dto.halfDayWorkHours() != null) shiftTiming.setHalfDayWorkHours(dto.halfDayWorkHours());
        if (dto.overtimeThreshold() != null) shiftTiming.setOvertimeThreshold(dto.overtimeThreshold());

        return shiftTimingMapper.toDto(shiftTimingRepository.save(shiftTiming));
    }

    @Transactional
    public void deleteShiftTiming(Long id) {
        ShiftTiming shiftTiming = shiftTimingRepository.findByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Shift timing with ID " + id + " was not found in this organization"));
        shiftTimingRepository.delete(shiftTiming);
    }
}
