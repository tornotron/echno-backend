package org.tornotron.echno_backend.leave;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.multitenancy.WithoutTenant;

import java.time.LocalDate;
import java.util.List;

/**
 * Runs {@link EarnedLeaveAccrualService} once a day for every organization whose Earned Leave
 * accrues by days worked, so each month is credited the day after it closes. Each run posts only
 * months not yet posted, so a missed day is caught up on the next and a rerun credits nothing.
 *
 * <p>{@code @Scheduled} elects no leader, so on N replicas the pass runs N times; the balance lock
 * and the accrual entry's unique key make the second pass find the month posted.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "echno.leave.earned-accrual.enabled", havingValue = "true", matchIfMissing = true)
public class EarnedLeaveAccrualJob {

    private final EarnedLeaveSettingsRepository settingsRepository;
    private final EarnedLeaveAccrualService accrualService;
    private final TenantScopedJobRunner tenantScopedJobRunner;

    public EarnedLeaveAccrualJob(EarnedLeaveSettingsRepository settingsRepository,
                                 EarnedLeaveAccrualService accrualService,
                                 TenantScopedJobRunner tenantScopedJobRunner) {
        this.settingsRepository = settingsRepository;
        this.accrualService = accrualService;
        this.tenantScopedJobRunner = tenantScopedJobRunner;
    }

    /** One pass. Never throws: Spring stops rescheduling a method that does. */
    @Scheduled(cron = "${echno.leave.earned-accrual.cron:0 30 2 * * *}",
            zone = "${echno.site.zone:Asia/Kolkata}")
    @WithoutTenant("The Earned Leave accrual job belongs to no organization: it reads which organizations "
            + "accrue by days worked, ids only, and establishes a tenant per organization before reading "
            + "an employee, an attendance row or a balance")
    public void run() {
        try {
            runPass(accrualService.today());
        } catch (Exception e) {
            log.error("Earned Leave accrual pass failed: {}", e.getMessage(), e);
        }
    }

    /** One pass over every organization with days-worked accrual on. @return Months posted. */
    public int runPass(LocalDate today) {
        List<Long> organizations = settingsRepository.findOrganizationIdsWithAccrualEnabled();
        int posted = 0;
        int failed = 0;
        for (Long orgId : organizations) {
            try {
                posted += tenantScopedJobRunner.callForTenant(orgId, () -> accrualService.accrueOrganization(today));
            } catch (Exception e) {
                failed++;
                log.error("Earned Leave accrual could not run for organization {}: {}", orgId, e.getMessage(), e);
            }
        }
        log.info("Earned Leave accrual on {} looked at {} organization(s): {} month(s) posted, {} failed",
                today, organizations.size(), posted, failed);
        return posted;
    }
}
