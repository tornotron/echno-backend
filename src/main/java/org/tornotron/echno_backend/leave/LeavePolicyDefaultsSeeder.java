package org.tornotron.echno_backend.leave;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;
import org.tornotron.echno_backend.organization.Organization;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * The leave types a freshly created organization starts with: Casual/Sick, Earned, Maternity
 * and Paternity.
 *
 * <p>Idempotent per leave-type code, so a rerun for an organization that already holds a code
 * changes nothing and never overwrites what the organization has since configured. Nothing here
 * ran for organizations created before it existed; the one type back-filled for those is
 * Paternity, by changeset 123, keyed the same way. The defaults are a starting point an
 * administrator edits on the Leave Policies screen: the organization sets its own rules, and
 * these are kept minimal. Any other type is the organization's own to add.
 *
 * <p>Every default runs on the calendar year: the leave year starts in January and resets on
 * 31 December. The cycle is each policy's {@code leaveYearStartMonth}, so an organization that
 * runs another cycle sets it on the type when it creates one.
 *
 * <p>Casual/Sick Leave (code CL) covers short-notice leave and illness alike; there is no separate
 * Sick Leave type. Earned Leave is the only default that carries its unused balance into the
 * next leave year: it has no carry-forward limit, and every other default has a limit of zero. The carry rule is read from that limit, not
 * from the type's code or name. Carried Earned Leave does not expire: no default sets
 * {@code carryForwardExpiryMonths}. Maternity and Paternity are credited in full once the employee
 * qualifies, apply to one gender, and need a supporting document ({@code requiresAttachment}), so
 * a request under either cannot be submitted without proof. A policy with no carry-forward limit
 * carries its whole unused balance, which for a 182-day entitlement credited in full each year
 * would stack a second entitlement on top of the first. Changeset 148 applies the same limit to
 * the maternity and paternity policies organizations already hold. Changeset 163 brings the
 * copies earlier versions seeded in line where nobody configured them: it retires an unused Sick
 * Leave, moves Casual Leave to the calendar year with no carry-forward, and renames it
 * Casual/Sick Leave.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeavePolicyDefaultsSeeder {

    /** One type for short-notice leave and sickness alike. The code stays CL. */
    public static final String CASUAL_NAME = "Casual/Sick Leave";
    public static final String PATERNITY_CODE = "PL";
    public static final String PATERNITY_NAME = "Paternity Leave";

    private final LeavePolicyRepository policyRepository;
    private final TenantEntityHelper tenantEntityHelper;
    private final EarnedLeaveSettingsRepository earnedLeaveSettingsRepository;
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /**
     * Seeds every default leave type the current organization does not already hold.
     *
     * @return How many policies were created.
     */
    @Transactional
    public int seedDefaults() {
        Long organizationId = TenantContext.getCurrentOrgId();
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        int created = 0;
        for (LeavePolicy template : defaults()) {
            if (policyRepository.existsByOrganizationIdAndLeaveTypeCode(organizationId, template.getLeaveTypeCode())) {
                continue;
            }
            template.setOrganization(organization);
            policyRepository.save(template);
            created++;
        }
        if (created > 0) {
            log.info("Seeded {} default leave policies for organization {}", created, organizationId);
        }
        seedEarnedLeaveSettings(organization);
        return created;
    }

    /**
     * Gives the organization the default Earned Leave rules unless it has its own: its Earned Leave
     * (the one active policy coded EL) accrues 0.5 day per 20 days worked from the current month,
     * and encashment opens at a balance of 36 days.
     */
    private void seedEarnedLeaveSettings(Organization organization) {
        if (earnedLeaveSettingsRepository.findByOrganizationId(organization.getId()).isPresent()) {
            return;
        }
        List<LeavePolicy> earned = policyRepository.findByOrganizationIdAndIsActiveTrue(organization.getId()).stream()
                .filter(policy -> EarnedLeaveSettingsService.EARNED_LEAVE_CODE.equals(policy.getLeaveTypeCode()))
                .toList();
        LeavePolicy policy = earned.size() == 1 ? earned.get(0) : null;
        EarnedLeaveSettings settings = EarnedLeaveSettingsService.defaults(policy);
        settings.setOrganization(organization);
        if (Boolean.TRUE.equals(settings.getAccrualEnabled()) && policy.getDaysWorkedAccrualFrom() == null) {
            policy.setDaysWorkedAccrualFrom(LocalDate.now(siteClock).withDayOfMonth(1));
            policyRepository.save(policy);
        }
        earnedLeaveSettingsRepository.save(settings);
    }

    /** The four default policies, fresh instances each call so a save cannot alias a template. */
    static List<LeavePolicy> defaults() {
        LeavePolicy casual = policy("CL", CASUAL_NAME,
                "Short-notice leave for personal matters or illness.", 12.0, 0);
        casual.setCarryForwardLimit(0.0);
        return List.of(
                casual,
                policy("EL", "Earned Leave", "Planned leave earned with service.", 15.0, 1),
                entitlement("ML", "Maternity Leave", "Leave for childbirth and recovery.", 182.0, "FEMALE",
                        "Medical certificate or hospital discharge summary", 2),
                entitlement(PATERNITY_CODE, PATERNITY_NAME, "Leave for a father around the birth of a child.",
                        7.0, "MALE", "Birth certificate or hospital discharge summary", 3));
    }

    private static LeavePolicy policy(String code, String name, String description, double quota, int order) {
        LeavePolicy policy = new LeavePolicy();
        policy.setLeaveTypeCode(code);
        policy.setLeaveTypeName(name);
        policy.setDescription(description);
        policy.setAnnualQuota(quota);
        policy.setDisplayOrder(order);
        policy.setIsActive(true);
        return policy;
    }

    private static LeavePolicy entitlement(String code, String name, String description, double quota,
                                           String gender, String documentNote, int order) {
        LeavePolicy policy = policy(code, name, description, quota, order);
        policy.setApplicableGenders(gender);
        policy.setAccrualMethod(AccrualMethod.IN_FULL_ON_QUALIFYING);
        policy.setRequiresAttachment(true);
        policy.setSupportingDocumentNote(documentNote);
        policy.setAllowHalfDay(false);
        policy.setCarryForwardLimit(0.0);
        return policy;
    }
}
