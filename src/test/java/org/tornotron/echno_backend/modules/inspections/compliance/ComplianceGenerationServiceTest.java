package org.tornotron.echno_backend.modules.inspections.compliance;

import org.tornotron.echno_backend.modules.inspections.events.InspectionEventRecorder;
import org.tornotron.echno_backend.modules.inspections.compliance.ai.ComplianceAiProperties;
import org.tornotron.echno_backend.modules.inspections.service.ObservationService;
import org.mockito.Spy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.modules.inspections.compliance.ai.OpenAiCompatibleComplianceService;
import org.tornotron.echno_backend.modules.inspections.compliance.repository.ComplianceRuleRepository;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapper;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.project.enums.ProjectType;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the precondition handling in {@link ComplianceGenerationService}. Each
 * unmet precondition must surface a clear 4xx exception (rather than silently returning
 * an empty list), so the frontend's error toast can tell the user exactly what to fix.
 * Pure Mockito, no database.
 */
@ExtendWith(MockitoExtension.class)
class ComplianceGenerationServiceTest {

    private static final Long PROJECT_ID = 42L;
    private static final Long ORG_ID = 7L;

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ComplianceRuleRepository ruleRepository;
    @Mock
    private OpenAiCompatibleComplianceService complianceAiService;
    @Mock
    private InspectionRepository inspectionRepository;
    @Mock
    private DocumentNumberAllocator numberGen;
    @Mock
    private TenantEntityHelper tenantEntityHelper;
    @Mock
    private InspectionMapper inspectionMapper;
    @Mock
    private TransactionRetryTemplate retryTemplate;

    @Mock
    private InspectionEventRecorder events;

    @Mock
    private ObservationService observations;

    @Spy
    private ComplianceAiProperties aiProperties = new ComplianceAiProperties();

    @InjectMocks
    private ComplianceGenerationService service;

    /**
     * The retry template is the transaction boundary in production; here it only has to run
     * the block it is handed, so the phase split is exercised without a database. The read
     * phase every test reaches uses the two-argument form; the write phase uses the form
     * that also nominates a unique violation as retryable, and only the tests that get past
     * the model call reach it, so that stub is lenient.
     */
    @BeforeEach
    @SuppressWarnings("unchecked")
    void runWorkInline() {
        when(retryTemplate.execute(anyString(), any(Supplier.class)))
                .thenAnswer(invocation -> invocation.getArgument(1, Supplier.class).get());
        lenient().when(retryTemplate.execute(anyString(), any(Predicate.class), any(Supplier.class)))
                .thenAnswer(invocation -> invocation.getArgument(2, Supplier.class).get());
    }

    private Project project(ProjectType type, String address) {
        Project project = new Project();
        project.setProjectName("Test Project");
        project.setProjectType(type);
        project.setProjectAddress(address);
        return project;
    }

    @Test
    void projectNotFound_throwsResourceNotFound() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("No project with id " + PROJECT_ID);
    }

    @Test
    void noProjectType_throwsInvalidRequest() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project(null, "12 Mount Road, Chennai, Tamil Nadu")));

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("no type set");
    }

    @Test
    void noStateAndAnAddressThatNamesNone_throwsInvalidRequest() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project(ProjectType.RESIDENTIAL, "No state named here")));

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("no state set");
    }

    @Test
    void statedState_isPreferredOverScrapingTheAddress() {
        // The reason the field exists: an address of "Chennai" names no state, so the scan
        // finds nothing and generation used to be impossible for a perfectly ordinary address.
        Project project = project(ProjectType.RESIDENTIAL, "12 Mount Road, Chennai");
        project.setProjectState("Tamil Nadu");
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project));
        when(ruleRepository.findByStateIgnoreCaseAndProjectTypeAndActiveTrue("Tamil Nadu", ProjectType.RESIDENTIAL))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("No compliance rules are registered")
                .hasMessageContaining("Tamil Nadu");
    }

    @Test
    void statedState_winsOverADifferentStateInTheAddress() {
        Project project = project(ProjectType.RESIDENTIAL, "Site office, Kerala");
        project.setProjectState("Karnataka");
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project));
        when(ruleRepository.findByStateIgnoreCaseAndProjectTypeAndActiveTrue("Karnataka", ProjectType.RESIDENTIAL))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("Karnataka");
    }

    @Test
    void noRulesForJurisdiction_throwsInvalidRequest() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project(ProjectType.RESIDENTIAL, "12 Mount Road, Chennai, Tamil Nadu")));
        when(ruleRepository.findByStateIgnoreCaseAndProjectTypeAndActiveTrue("Tamil Nadu", ProjectType.RESIDENTIAL))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("No compliance rules are registered")
                .hasMessageContaining("Tamil Nadu");
    }

    @Test
    void aiNotConfigured_throwsInvalidRequest() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project(ProjectType.RESIDENTIAL, "12 Mount Road, Chennai, Tamil Nadu")));
        when(ruleRepository.findByStateIgnoreCaseAndProjectTypeAndActiveTrue(anyString(), any()))
                .thenReturn(List.of(new org.tornotron.echno_backend.modules.inspections.compliance.domain.ComplianceRule()));
        when(complianceAiService.suggestCompliances(any(Project.class), anyString(), any(), any()))
                .thenReturn(List.of());
        when(complianceAiService.isConfigured()).thenReturn(false);

        assertThatThrownBy(() -> service.generateForProject(PROJECT_ID, ORG_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("AI service is not configured");
    }

    /**
     * The orchestrator must hold no transaction of its own, because its middle phase is an
     * external model call, which runs at roughly 1.7 seconds a rule. A {@code @Transactional}
     * here would put that call back inside a transaction and pin one of twenty pool
     * connections for its duration. The two transactions belong to the read and write phases,
     * which reach them through {@code TransactionRetryTemplate}.
     *
     * <p>Both overloads are checked, because the one that does the work is the one taking a
     * progress sink and an annotation on it would be just as wrong and much easier to miss.
     */
    @Test
    @MockitoSettings(strictness = Strictness.LENIENT)
    void orchestratorOwnsNoTransaction() throws Exception {
        Method twoArg = ComplianceGenerationService.class
                .getMethod("generateForProject", Long.class, Long.class);
        Method withProgress = ComplianceGenerationService.class
                .getMethod("generateForProject", Long.class, Long.class,
                        ComplianceGenerationProgress.class);

        assertThat(twoArg.getAnnotation(Transactional.class)).isNull();
        assertThat(withProgress.getAnnotation(Transactional.class)).isNull();
    }

    @Test
    void aiConfiguredButNoSuggestions_returnsEmpty() {
        when(projectRepository.findByIdAndOrganization_Id(PROJECT_ID, ORG_ID))
                .thenReturn(Optional.of(project(ProjectType.RESIDENTIAL, "12 Mount Road, Chennai, Tamil Nadu")));
        when(ruleRepository.findByStateIgnoreCaseAndProjectTypeAndActiveTrue(anyString(), any()))
                .thenReturn(List.of(new org.tornotron.echno_backend.modules.inspections.compliance.domain.ComplianceRule()));
        when(complianceAiService.suggestCompliances(any(Project.class), anyString(), any(), any()))
                .thenReturn(List.of());
        when(complianceAiService.isConfigured()).thenReturn(true);

        assertThat(service.generateForProject(PROJECT_ID, ORG_ID)).isEmpty();
    }
}
