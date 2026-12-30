package org.tornotron.echno_backend.organization;

import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.billing.Feature;
import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.PlanFeature;
import org.tornotron.echno_backend.billing.Subscription;
import org.tornotron.echno_backend.billing.UsageRecord;
import org.tornotron.echno_backend.billing.components.SubscriptionCache;
import org.tornotron.echno_backend.billing.dto.BillingMapper;
import org.tornotron.echno_backend.billing.entitlement.PastDueGracePolicy;
import org.tornotron.echno_backend.billing.enums.FeatureType;
import org.tornotron.echno_backend.billing.enums.QuotaPeriod;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.repositories.PlanRepository;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.repositories.UsageRecordRepository;
import org.tornotron.echno_backend.billing.services.SubscriptionService;
import org.tornotron.echno_backend.common.exception.SubscriptionAccessDeniedException;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.modules.access.api.AccessStartingRoles;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationSimpleDto;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The organization limit end to end through the real entitlement decision: the account's first
 * organization counts toward its plan's CREATE_ORGANIZATION limit (#1161).
 *
 * <p>{@link SubscriptionService} is the real one, over a STARTER plan whose limit is 3 as 082
 * seeds it; only its repositories are mocked. The creation was metered as usage rows before, and
 * the first creation's row was always dropped because the new organization had no subscription to
 * record it against, so a STARTER account could have 4. The limit is now the number of
 * organizations the account created that still exist.
 */
class OrganizationLimitTest {

    private static final Long CREATOR_USER_ID = 7L;
    private static final Long FIRST_ORG_ID = 11L;
    private static final Long NEW_ORG_ID = 42L;
    private static final Long FEATURE_ID = 3L;
    private static final long STARTER_LIMIT = 3L;

    private final OrganizationRepository repository = mock(OrganizationRepository.class);
    private final EmployeeService employeeService = mock(EmployeeService.class);
    private final UserContextService userContextService = mock(UserContextService.class);
    private final OrganizationMapper organizationMapper = mock(OrganizationMapper.class);
    private final SubscriptionCache subscriptionCache = mock(SubscriptionCache.class);
    private final UsageRecordRepository usageRecordRepository = mock(UsageRecordRepository.class);

    private final SubscriptionService subscriptionService = new SubscriptionService(
            mock(SubscriptionRepository.class), mock(PlanRepository.class), usageRecordRepository,
            subscriptionCache, new PastDueGracePolicy(7));

    private final OrganizationService service = new OrganizationService(repository,
            mock(AttachmentService.class), mock(FileStorageService.class), mock(IdentityProvider.class),
            mock(IdentityLinks.class), mock(AccessStartingRoles.class), subscriptionService,
            userContextService, employeeService, organizationMapper,
            mock(OrganizationSecurityService.class), mock(OrganizationOnboardingSeeder.class),
            new PayloadValidator(Validation.buildDefaultValidatorFactory().getValidator()), new org.tornotron.echno_backend.support.StaffReaderView());

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    /** The creator, acting in their first organization, which holds a STARTER subscription. */
    private void creatorOnStarter() {
        User creator = mock(User.class);
        when(creator.getId()).thenReturn(CREATOR_USER_ID);
        when(userContextService.getCurrentUser()).thenReturn(creator);
        TenantContext.setCurrentOrgId(FIRST_ORG_ID);

        Feature feature = Feature.builder().id(FEATURE_ID).code("CREATE_ORGANIZATION")
                .featureType(FeatureType.QUOTA).build();
        PlanFeature limit = PlanFeature.builder().feature(feature).enabled(true)
                .quotaLimit(STARTER_LIMIT).quotaPeriod(QuotaPeriod.TOTAL).build();
        Plan starter = Plan.builder().id(2L).code("STARTER").planFeatures(Set.of(limit)).build();
        Instant now = Instant.now();
        Subscription subscription = Subscription.builder()
                .id(1L).organizationId(FIRST_ORG_ID).userId(CREATOR_USER_ID).plan(starter)
                .status(SubscriptionStatus.ACTIVE)
                .currentPeriodStart(now.minus(1, ChronoUnit.DAYS))
                .currentPeriodEnd(now.plus(29, ChronoUnit.DAYS))
                .build();
        when(subscriptionCache.get(FIRST_ORG_ID)).thenReturn(BillingMapper.toSubscriptionSnapshot(subscription));

        when(repository.existsByOrganizationEmail(any())).thenReturn(false);
        when(repository.save(any(Organization.class))).thenAnswer(invocation -> {
            Organization toSave = invocation.getArgument(0);
            toSave.setId(NEW_ORG_ID);
            return toSave;
        });
        EmployeeDto employee = EmployeeDto.builder()
                .id(5L)
                .build();
        when(employeeService.joinOrganization(eq(CREATOR_USER_ID), eq(NEW_ORG_ID), any())).thenReturn(employee);
        when(organizationMapper.toSimpleDto(any())).thenReturn(new OrganizationSimpleDto(null, null, null, null, null, null, null, null, null, null, null, null, null));
    }

    private void owns(long organizations) {
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(organizations);
    }

    private static OrganizationCreationDto creationDto() {
        OrganizationCreationDto dto = OrganizationCreationDto.builder()
                .organizationName("Acme Builders")
                .organizationEmail("acme@example.test")
                .organizationAddress("1 Site Road")
                .organizationPhone("0000000000")
                .build();
        return dto;
    }

    @Test
    void aStarterAccountMayHaveThreeOrganizationsInAllTheFirstIncluded() {
        creatorOnStarter();

        // The second and the third: the first already counts, so these bring the total to 3.
        owns(1);
        service.addOrganization(creationDto(), null);
        // A creation switches the context to the new organization; the creator acts in the
        // first one again, where the plan is.
        TenantContext.setCurrentOrgId(FIRST_ORG_ID);
        owns(2);
        service.addOrganization(creationDto(), null);

        verify(repository, org.mockito.Mockito.times(2)).save(any(Organization.class));
    }

    @Test
    void aFourthOrganizationOnStarterIsRefused() {
        // No usage row was ever written for the first organization, which is exactly the state
        // every account was left in. Summed from usage rows, the account had used 2 of 3 here and
        // was let through to a fourth.
        creatorOnStarter();
        when(usageRecordRepository.sumUsageForPeriod(any(), any(), any(), any())).thenReturn(2L);
        owns(3);

        assertThatExceptionOfType(SubscriptionAccessDeniedException.class)
                .isThrownBy(() -> service.addOrganization(creationDto(), null))
                .satisfies(ex -> {
                    assertThat(ex.getQuotaLimit()).isEqualTo(STARTER_LIMIT);
                    assertThat(ex.getCurrentUsage()).isEqualTo(3L);
                    assertThat(ex.getMessage()).contains("covers 3 organizations in total, your first one included");
                });
        verify(repository, never()).save(any(Organization.class));
    }

    @Test
    void creationsAlreadyRecordedAsUsageAreNotCountedASecondTime() {
        // An account on a stack that ran the metered code has usage rows for its later
        // organizations. Those rows describe the same organizations the count sees, so they are
        // not added on top: with 2 organizations and 2 legacy rows the account is at 2 of 3,
        // not 4 of 3, and may create its third.
        creatorOnStarter();
        when(usageRecordRepository.sumUsageForPeriod(any(), any(), any(), any())).thenReturn(2L);
        owns(2);

        service.addOrganization(creationDto(), null);

        verify(repository).save(any(Organization.class));
        verify(usageRecordRepository, never()).sumUsageForPeriod(any(), any(), any(), any());
        verify(usageRecordRepository, never()).save(any(UsageRecord.class));
    }

    @Test
    void deletingAnOrganizationGivesItsPlaceBack() {
        // At the limit, one organization is deleted: the count drops and a new one fits, with no
        // usage to refund against whichever organization the deleter happened to be acting in.
        creatorOnStarter();
        when(repository.findById(NEW_ORG_ID)).thenReturn(java.util.Optional.of(new Organization()));
        service.deleteAnOrganization(NEW_ORG_ID);
        owns(2);

        service.addOrganization(creationDto(), null);

        verify(repository).deleteById(NEW_ORG_ID);
        verify(repository).save(any(Organization.class));
        verify(usageRecordRepository, never()).save(any(UsageRecord.class));
    }

    @Test
    void theReportedAccessMatchesWhatACreationMeets() {
        // The feature-access endpoint answers CREATE_ORGANIZATION through the same rule, so it
        // reports 3 of 3 and refuses where the legacy usage rows alone would read 2 of 3.
        creatorOnStarter();
        when(usageRecordRepository.sumUsageForPeriod(any(), any(), any(), any())).thenReturn(2L);
        owns(3);

        var access = service.createOrganizationAccess(userContextService.getCurrentUser());

        assertThat(access.allowed()).isFalse();
        assertThat(access.currentUsage()).isEqualTo(3L);
        assertThat(access.quotaLimit()).isEqualTo(STARTER_LIMIT);
    }

    @Test
    void theCheckSeesTheFirstOrganizationRatherThanZero() {
        creatorOnStarter();
        owns(1);

        assertThat(subscriptionService.checkFeatureAccess(FIRST_ORG_ID, "CREATE_ORGANIZATION", 1L).currentUsage())
                .isEqualTo(1L);
        assertThat(subscriptionService.checkFeatureAccess(FIRST_ORG_ID, "CREATE_ORGANIZATION", STARTER_LIMIT).allowed())
                .isFalse();
        verify(usageRecordRepository, never()).sumUsageForPeriod(any(), any(), any(), any());
    }
}
