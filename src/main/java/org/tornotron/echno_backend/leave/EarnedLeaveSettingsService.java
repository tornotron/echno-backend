package org.tornotron.echno_backend.leave;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveSettingsDto;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveSettingsUpdateDto;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reads and saves an organization's Earned Leave rules ({@link EarnedLeaveSettings}), and seeds the
 * defaults for a new organization.
 *
 * <p>Turning days-worked accrual on, or pointing it at another policy, stamps the policy with the
 * month it starts ({@link LeavePolicy#getDaysWorkedAccrualFrom()}): the current month, so a month
 * that has closed keeps what it accrued. Turning it off clears the stamp, and the policy accrues by
 * its own rule again from the current month. Months the accrual job already posted keep their
 * ledger rows either way.
 */
@Service
public class EarnedLeaveSettingsService {

    /** The code the default Earned Leave is seeded with. */
    static final String EARNED_LEAVE_CODE = "EL";

    private final EarnedLeaveSettingsRepository settingsRepository;
    private final LeavePolicyRepository policyRepository;
    private final TenantEntityHelper tenantEntityHelper;
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    public EarnedLeaveSettingsService(EarnedLeaveSettingsRepository settingsRepository,
                                      LeavePolicyRepository policyRepository,
                                      TenantEntityHelper tenantEntityHelper) {
        this.settingsRepository = settingsRepository;
        this.policyRepository = policyRepository;
        this.tenantEntityHelper = tenantEntityHelper;
    }

    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /** The rules in force for the current organization. */
    @Transactional(readOnly = true)
    public EarnedLeaveSettingsDto getSettings() {
        return toDto(effectiveSettings());
    }

    /**
     * The rules in force for the current organization: its saved row, or, for one that has never
     * had one, the default encashment rules on its Earned Leave with accrual off, since nothing
     * stamps a policy for days-worked accrual until settings are saved. Not persisted.
     */
    @Transactional(readOnly = true)
    public EarnedLeaveSettings effectiveSettings() {
        Long organizationId = TenantContext.getCurrentOrgId();
        return settingsRepository.findByOrganizationId(organizationId).orElseGet(() -> {
            EarnedLeaveSettings settings = defaults(soleEarnedLeave(organizationId).orElse(null));
            settings.setAccrualEnabled(false);
            return settings;
        });
    }

    /**
     * Saves the current organization's rules whole.
     *
     * @throws InvalidRequestException if accrual or encashment is on without a policy, the policy does
     *     not accrue monthly while days-worked accrual is on, or a cap is not in half-day steps.
     * @throws ResourceNotFoundException if the policy is not one of this organization's.
     */
    @Transactional
    public EarnedLeaveSettingsDto updateSettings(EarnedLeaveSettingsUpdateDto dto) {
        Long organizationId = TenantContext.getCurrentOrgId();
        LeavePolicy policy = dto.leavePolicyId() == null ? null
                : policyRepository.findByIdAndOrganization_Id(dto.leavePolicyId(), organizationId)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Leave policy with ID " + dto.leavePolicyId() + " was not found in this organization"));
        boolean accrual = Boolean.TRUE.equals(dto.accrualEnabled());
        boolean encashment = Boolean.TRUE.equals(dto.encashmentEnabled());
        if ((accrual || encashment) && policy == null) {
            throw new InvalidRequestException(
                    "Choose the leave policy that is the Earned Leave before turning on accrual or encashment");
        }
        if (accrual && policy.getAccrualMethod() != AccrualMethod.MONTHLY) {
            throw new InvalidRequestException("Leave policy '" + policy.getLeaveTypeName()
                    + "' is credited in full once the employee qualifies, so it cannot accrue by days worked");
        }
        if (dto.encashmentMaxDaysPerRequest() != null) {
            LeaveDays.requireHalfDayStep(dto.encashmentMaxDaysPerRequest(), "encashmentMaxDaysPerRequest");
        }

        EarnedLeaveSettings settings = settingsRepository.findByOrganizationId(organizationId).orElseGet(() -> {
            EarnedLeaveSettings fresh = new EarnedLeaveSettings();
            fresh.setOrganization(tenantEntityHelper.resolveCurrentOrganization());
            return fresh;
        });

        LeavePolicy previous = Boolean.TRUE.equals(settings.getAccrualEnabled()) ? settings.getLeavePolicy() : null;
        LeavePolicy next = accrual ? policy : null;
        if (previous != null && (next == null || !Objects.equals(previous.getId(), next.getId()))) {
            previous.setDaysWorkedAccrualFrom(null);
            policyRepository.save(previous);
        }
        if (next != null && next.getDaysWorkedAccrualFrom() == null) {
            next.setDaysWorkedAccrualFrom(LocalDate.now(siteClock).withDayOfMonth(1));
            policyRepository.save(next);
        }

        settings.setLeavePolicy(policy);
        settings.setAccrualEnabled(accrual);
        settings.setAccrualDays(dto.accrualDays());
        settings.setAccrualPerDaysWorked(dto.accrualPerDaysWorked());
        settings.setEncashmentEnabled(encashment);
        settings.setEncashmentThreshold(dto.encashmentThreshold());
        settings.setEncashmentMaxDaysPerRequest(dto.encashmentMaxDaysPerRequest());
        return toDto(settingsRepository.save(settings));
    }

    private Optional<LeavePolicy> soleEarnedLeave(Long organizationId) {
        List<LeavePolicy> earned = policyRepository.findByOrganizationIdAndIsActiveTrue(organizationId).stream()
                .filter(policy -> EARNED_LEAVE_CODE.equals(policy.getLeaveTypeCode()))
                .toList();
        return earned.size() == 1 ? Optional.of(earned.get(0)) : Optional.empty();
    }

    static EarnedLeaveSettings defaults(LeavePolicy earned) {
        EarnedLeaveSettings settings = new EarnedLeaveSettings();
        settings.setLeavePolicy(earned);
        settings.setAccrualEnabled(earned != null && earned.getAccrualMethod() == AccrualMethod.MONTHLY);
        settings.setEncashmentEnabled(earned != null);
        return settings;
    }

    static EarnedLeaveSettingsDto toDto(EarnedLeaveSettings settings) {
        LeavePolicy policy = settings.getLeavePolicy();
        return new EarnedLeaveSettingsDto(
                policy == null ? null : policy.getId(),
                policy == null ? null : policy.getLeaveTypeName(),
                Boolean.TRUE.equals(settings.getAccrualEnabled()),
                settings.getAccrualDays(),
                settings.getAccrualPerDaysWorked(),
                policy == null || !Boolean.TRUE.equals(settings.getAccrualEnabled()) ? null
                        : policy.getDaysWorkedAccrualFrom(),
                Boolean.TRUE.equals(settings.getEncashmentEnabled()),
                settings.getEncashmentThreshold(),
                settings.getEncashmentMaxDaysPerRequest());
    }
}
