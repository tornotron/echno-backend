package org.tornotron.echno_backend.organization;

import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.billing.dto.FeatureAccessResultDto;
import org.tornotron.echno_backend.billing.services.SubscriptionService;
import org.tornotron.echno_backend.common.exception.SubscriptionAccessDeniedException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationSimpleDto;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.tornotron.echno_backend.common.payload.PayloadValidator;

/**
 * The billing rule on creating an organization.
 *
 * <p>A self-registered account holds no subscription and belongs to nothing, so charging it for the
 * organization it needs in order to do anything at all is a closed loop: the account cannot act and
 * cannot buy its way out. Creating the first organization is therefore treated as part of signing
 * up. Everything after the first still goes through the feature check, and that check counts the
 * first, which is what these tests hold apart.
 */
@ExtendWith(MockitoExtension.class)
class OrganizationServiceEntitlementTest {

    @Mock private OrganizationRepository repository;
    @Mock private AttachmentService attachmentService;
    @Mock private FileStorageService fileStorageService;
    @Mock private IdentityProvider identityProvider;
    @Mock private SubscriptionService subscriptionService;
    @Mock private UserContextService userContextService;
    @Mock private EmployeeService employeeService;
    @Mock private OrganizationMapper organizationMapper;
    @Mock private OrganizationSecurityService orgSecurity;
    @Mock private OrganizationOnboardingSeeder onboardingSeeder;

    private static final Long CREATOR_USER_ID = 7L;
    private static final Long CURRENT_ORG_ID = 11L;
    private static final Long NEW_ORG_ID = 42L;
    private static final Long CREATOR_EMPLOYEE_ID = 5L;
    private static final String CREATE_ORGANIZATION = "CREATE_ORGANIZATION";

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private OrganizationService service() {
        return new OrganizationService(repository, attachmentService, fileStorageService,
                identityProvider, org.mockito.Mockito.mock(IdentityLinks.class), org.mockito.Mockito.mock(org.tornotron.echno_backend.modules.access.api.AccessStartingRoles.class), subscriptionService, userContextService, employeeService,
                organizationMapper, orgSecurity, onboardingSeeder,
                new PayloadValidator(Validation.buildDefaultValidatorFactory().getValidator()), new org.tornotron.echno_backend.support.StaffReaderView());
    }

    private OrganizationCreationDto creationDto() {
        OrganizationCreationDto dto = OrganizationCreationDto.builder()
                .organizationName("Acme Builders")
                .organizationEmail("acme@example.test")
                .organizationAddress("1 Site Road")
                .organizationPhone("0000000000")
                .build();
        return dto;
    }

    /** Stubs the collaborators a creation needs once it is past the entitlement check. */
    private void stubSuccessfulCreation() {
        when(repository.existsByOrganizationEmail(any())).thenReturn(false);
        when(repository.save(any(Organization.class))).thenAnswer(invocation -> {
            Organization toSave = invocation.getArgument(0);
            toSave.setId(NEW_ORG_ID);
            return toSave;
        });

        EmployeeDto creatorEmployee = EmployeeDto.builder()
                .id(CREATOR_EMPLOYEE_ID)
                .build();
        when(employeeService.joinOrganization(eq(CREATOR_USER_ID), eq(NEW_ORG_ID), any()))
                .thenReturn(creatorEmployee);
        when(organizationMapper.toSimpleDto(any())).thenReturn(new OrganizationSimpleDto(null, null, null, null, null, null, null, null, null, null, null, null, null));
    }

    private User creator() {
        User creator = mock(User.class);
        when(creator.getId()).thenReturn(CREATOR_USER_ID);
        when(userContextService.getCurrentUser()).thenReturn(creator);
        TenantContext.setCurrentOrgId(CURRENT_ORG_ID);
        return creator;
    }

    @Test
    void firstOrganizationIsCreatedWithoutAnySubscriptionCheck() {
        // Aneesh's case: registered through the public page, holds no subscription, owns nothing.
        // Before this, the entitlement check refused him with 402 "No active subscription" and
        // onboarding had nowhere left to go.
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(0L);
        stubSuccessfulCreation();

        service().addOrganization(creationDto(), null);

        verify(repository).save(any(Organization.class));
        verify(subscriptionService, never()).checkFeatureAccess(any(), any());
        verify(subscriptionService, never()).checkFeatureAccess(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void theFirstOrganizationIsCountedWhenTheSecondIsChecked() {
        // The first creation needed no plan, but it is one of the organizations the plan's limit
        // covers. The check for the second is handed the one that already exists, not zero. #1161
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(1L);
        when(subscriptionService.checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L))
                .thenReturn(FeatureAccessResultDto.allowed(1L, 3L));
        stubSuccessfulCreation();

        service().addOrganization(creationDto(), null);

        verify(subscriptionService).checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L);
    }

    @Test
    void creatingAnOrganizationWritesNoUsageRecord() {
        // The limit is a count of the organizations that exist, so a usage row as well would
        // count each one twice. Before #1161 the first creation's row was silently dropped and
        // every later one was written.
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(0L);
        stubSuccessfulCreation();

        service().addOrganization(creationDto(), null);

        verify(subscriptionService, never()).recordUsage(any(), any(), any(), any());
        verify(subscriptionService, never()).recordUsageAfterCommit(any(), any(), any(), any());
    }

    @Test
    void aSecondOrganizationIsRefusedWhenThePlanDoesNotCoverIt() {
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(1L);
        when(repository.existsByOrganizationEmail(any())).thenReturn(false);
        when(subscriptionService.checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L))
                .thenReturn(FeatureAccessResultDto.noSubscription());

        assertThatExceptionOfType(SubscriptionAccessDeniedException.class)
                .isThrownBy(() -> service().addOrganization(creationDto(), null))
                .satisfies(ex -> {
                    // The refusal names the entitlement, so support can tell which one to look at.
                    org.assertj.core.api.Assertions.assertThat(ex.getFeatureCode())
                            .isEqualTo(CREATE_ORGANIZATION);
                    // The message used to be the raw reason, "No active subscription". True, and
                    // no use to someone who has never been asked to subscribe to anything and is
                    // looking at a button that stopped working. It has to say what governs the
                    // decision. See #642.
                    org.assertj.core.api.Assertions.assertThat(ex.getMessage())
                            .contains("needs a plan")
                            .contains("first organization needed no plan")
                            .contains("counts toward the organization limit");
                });

        // Nothing was created, and no Keycloak group was left behind for an org that does not exist.
        verify(repository, never()).save(any(Organization.class));
        verifyNoInteractions(identityProvider);
    }

    @Test
    void aRefusalOnAQuotaNamesTheLimitAndWhatHasBeenUsedAgainstIt() {
        // The case once a plan is actually granted, which is what the seeded catalogue makes
        // possible. A caller who has used their allowance needs to be told the number, not handed
        // the bare reason "Quota exceeded".
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(1L);
        when(repository.existsByOrganizationEmail(any())).thenReturn(false);
        when(subscriptionService.checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L))
                .thenReturn(FeatureAccessResultDto.quotaExceeded(3L, 3L));

        assertThatExceptionOfType(SubscriptionAccessDeniedException.class)
                .isThrownBy(() -> service().addOrganization(creationDto(), null))
                .satisfies(ex -> {
                    org.assertj.core.api.Assertions.assertThat(ex.getMessage())
                            .contains("covers 3 organizations in total, your first one included")
                            .contains("already have 3");
                    // The numbers still travel on the result for the frontend to render.
                    org.assertj.core.api.Assertions.assertThat(ex.getQuotaLimit()).isEqualTo(3L);
                    org.assertj.core.api.Assertions.assertThat(ex.getCurrentUsage()).isEqualTo(3L);
                });

        verify(repository, never()).save(any(Organization.class));
    }

    @Test
    void aRefusalOnASingleOrganizationLimitReadsAsSingular() {
        // The free tier's limit is 1, so this is the wording most callers will actually meet.
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(1L);
        when(repository.existsByOrganizationEmail(any())).thenReturn(false);
        when(subscriptionService.checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L))
                .thenReturn(FeatureAccessResultDto.quotaExceeded(1L, 1L));

        assertThatExceptionOfType(SubscriptionAccessDeniedException.class)
                .isThrownBy(() -> service().addOrganization(creationDto(), null))
                .withMessageContaining("covers 1 organization in total")
                .withMessageNotContaining("1 organizations");
    }

    @Test
    void aSecondOrganizationIsCreatedWhenThePlanCoversIt() {
        creator();
        when(repository.countByCreatorId(CREATOR_USER_ID.intValue())).thenReturn(1L);
        when(subscriptionService.checkFeatureAccess(CURRENT_ORG_ID, CREATE_ORGANIZATION, 1L))
                .thenReturn(FeatureAccessResultDto.unmetered());
        stubSuccessfulCreation();

        service().addOrganization(creationDto(), null);

        verify(repository).save(any(Organization.class));
    }

    @Test
    void anUnprovisionedAccountIsRefusedRatherThanFailingOnANullUser() {
        // Authenticated against Keycloak but with no local user record yet. Reading the id off
        // null would have surfaced as a 500 with nothing in it for the caller.
        when(userContextService.getCurrentUser()).thenReturn(null);
        when(repository.existsByOrganizationEmail(any())).thenReturn(false);

        assertThatExceptionOfType(org.springframework.security.access.AccessDeniedException.class)
                .isThrownBy(() -> service().addOrganization(creationDto(), null))
                .withMessageContaining("not provisioned yet");

        verify(repository, never()).save(any(Organization.class));
    }
}
