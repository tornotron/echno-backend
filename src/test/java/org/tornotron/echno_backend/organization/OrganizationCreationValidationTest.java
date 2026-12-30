package org.tornotron.echno_backend.organization;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.billing.services.SubscriptionService;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.service.OrganizationSecurityService;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.organization.mapper.OrganizationMapper;
import org.tornotron.echno_backend.user.UserContextService;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import org.tornotron.echno_backend.common.payload.PayloadValidator;

/**
 * Both organization controllers take the create payload as the JSON string part of a multipart
 * request and deserialize it by hand, so Spring never binds a bean and never validates one. The
 * ten constraints on {@link OrganizationCreationDto} were therefore decorative. These pin that
 * the service runs them itself, and that a rejected payload never reaches the repository.
 *
 * <p>A real Hibernate Validator with mocked collaborators: whether the constraints fire needs a
 * genuine validator, but no Spring context.
 */
@ExtendWith(MockitoExtension.class)
class OrganizationCreationValidationTest {

    private static ValidatorFactory factory;
    private Validator validator;

    @Mock
    private OrganizationRepository repository;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private IdentityProvider identityProvider;
    @Mock
    private SubscriptionService subscriptionService;
    @Mock
    private UserContextService userContextService;
    @Mock
    private EmployeeService employeeService;
    @Mock
    private OrganizationMapper organizationMapper;
    @Mock
    private OrganizationSecurityService orgSecurity;
    @Mock
    private OrganizationOnboardingSeeder onboardingSeeder;

    private OrganizationService service;

    @BeforeEach
    void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
        service = new OrganizationService(repository, attachmentService, fileStorageService,
                identityProvider, org.mockito.Mockito.mock(IdentityLinks.class), org.mockito.Mockito.mock(org.tornotron.echno_backend.modules.access.api.AccessStartingRoles.class), subscriptionService, userContextService, employeeService,
                organizationMapper, orgSecurity, onboardingSeeder, new PayloadValidator(validator), new org.tornotron.echno_backend.support.StaffReaderView());
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.close();
        }
    }

    private OrganizationCreationDto validDto() {
        OrganizationCreationDto dto = OrganizationCreationDto.builder()
                .organizationName("Meridian Builders")
                .organizationAddress("Plot 47, Sector 18, Gurugram")
                .organizationEmail("site@meridianbuilders.com")
                .organizationPhone("+919876543210")
                .build();
        return dto;
    }

    @Test
    void addOrganization_rejectsABlankName_beforeTouchingTheRepository() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationName("  ")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);

        verify(repository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addOrganization_rejectsAMalformedEmail() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationEmail("site-at-meridianbuilders")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);

        verify(repository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addOrganization_rejectsAMissingEmail() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationEmail(null)
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_rejectsABlankAddress() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationAddress("")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_rejectsAMissingPhone() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationPhone(null)
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_rejectsAWebsiteOverTheLimit() {
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationWebsite("https://" + "x".repeat(250) + ".com")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_acceptsATwoLetterName() {
        // The old minimum of three refused "3M", "HP" and "GE"; the form has never had one.
        // Failing past validation means it reached the duplicate-email check, which is mocked
        // here; what matters is that it is not a constraint failure.
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationName("3M")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_acceptsAFullPostalAddress() {
        // Sixty-seven characters, which the old cap of fifty would have refused.
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationAddress(
                "Plot 47, Sector 18, Udyog Vihar Phase IV, Gurugram, Haryana 122015")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_acceptsALongTopLevelDomain() {
        // The old pattern capped the top-level domain at six characters, refusing exactly the
        // domains this product's customers register.
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationEmail("site@meridian.construction")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addOrganization_acceptsAFifteenDigitInternationalNumber() {
        // E.164 allows fifteen digits, and the form sends the leading plus, so the string is
        // sixteen characters. The old maximum of fifteen refused it.
        OrganizationCreationDto dto = validDto().toBuilder()
                .organizationPhone("+123456789012345")
                .build();

        assertThatThrownBy(() -> service.addOrganization(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }
}
