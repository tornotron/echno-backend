package org.tornotron.echno_backend.organization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import jakarta.validation.Validation;
import org.tornotron.echno_backend.billing.services.SubscriptionService;
import org.tornotron.echno_backend.common.exception.TenantAccessDeniedException;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.organization.dto.OrganizationPatchDto;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.user.UserContextService;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.tornotron.echno_backend.common.payload.PayloadValidator;

/**
 * Batch organization update must authorize each id, because Organization is the
 * tenant root (not a TenantScopedEntity) and so is guarded by neither the org
 * filter nor the fail-closed load listener. Without the check a member of one
 * organization could patch another organization by passing its id.
 */
@ExtendWith(MockitoExtension.class)
class OrganizationServiceBatchAuthzTest {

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

    private OrganizationService service() {
        return new OrganizationService(repository, attachmentService, fileStorageService,
                identityProvider, org.mockito.Mockito.mock(IdentityLinks.class), org.mockito.Mockito.mock(org.tornotron.echno_backend.modules.access.api.AccessStartingRoles.class), subscriptionService, userContextService, employeeService,
                organizationMapper, orgSecurity, onboardingSeeder,
                new PayloadValidator(Validation.buildDefaultValidatorFactory().getValidator()), new org.tornotron.echno_backend.support.StaffReaderView());
    }

    private OrganizationPatchDto patch(long id) {
        OrganizationPatchDto dto = new OrganizationPatchDto(
                id,
                Map.of("name", "Renamed"));
        return dto;
    }

    @Test
    void rejectsUpdateToAnOrganizationTheCallerCannotAccess() {
        when(orgSecurity.isMember(2L)).thenReturn(false);

        assertThatExceptionOfType(TenantAccessDeniedException.class)
                .isThrownBy(() -> service().batchUpdateOrganization(List.of(patch(2L))));

        // Rejected before any data is loaded or written.
        verify(repository, never()).findAllById(anyList());
        verify(repository, never()).saveAll(any());
    }

    @Test
    void proceedsWhenTheCallerIsAMemberOrAdmin() {
        when(orgSecurity.isMember(1L)).thenReturn(true);
        when(repository.findAllById(anyList())).thenReturn(List.of());

        service().batchUpdateOrganization(List.of(patch(1L)));

        // Passed the guard and reached the persistence step.
        verify(repository).saveAll(any());
    }
}
