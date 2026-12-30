package org.tornotron.echno_backend.issue;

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
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.issue.dto.IssueCreationDto;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.mapper.IssueMapper;
import org.tornotron.echno_backend.task.TaskRepository;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import org.tornotron.echno_backend.common.payload.PayloadValidator;

/**
 * Both issue controllers take the create payload as the JSON string part of a multipart request
 * and deserialize it by hand, so Spring never binds a bean and never validates one. The
 * constraints on {@link IssueCreationDto} were therefore decorative. These pin that the service
 * runs them itself, and that a rejected payload never reaches the repository.
 *
 * <p>A real Hibernate Validator with mocked collaborators: whether the constraints fire needs a
 * genuine validator, but no Spring context.
 */
@ExtendWith(MockitoExtension.class)
class IssueCreationValidationTest {

    private static ValidatorFactory factory;
    private Validator validator;

    @Mock
    private IssueRepository issueRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private IssueMapper issueMapper;
    @Mock
    private EmployeeRepository employeeRepository;
    @Mock
    private CurrentEmployeeService currentEmployeeService;

    private IssueService service;

    @BeforeEach
    void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
        service = new IssueService(issueRepository, taskRepository, attachmentService,
                issueMapper, employeeRepository, currentEmployeeService,
                new PayloadValidator(validator),
                org.mockito.Mockito.mock(org.tornotron.echno_backend.project.ProjectRepository.class),
                org.mockito.Mockito.mock(org.tornotron.echno_backend.category.CategoryRepository.class), org.mockito.Mockito.mock(org.tornotron.echno_backend.clientremark.service.ClientRemarkGate.class));
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.close();
        }
    }

    private IssueCreationDto validDto() {
        IssueCreationDto dto = IssueCreationDto.builder()
                .title("Honeycombing on the block A raft")
                .description("Voids visible along the north edge of the pour after stripping.")
                .type("quality")
                .status(IssueStatus.open)
                .taskId(11L)
                .build();
        return dto;
    }

    @Test
    void addIssue_rejectsABlankTitle_beforeTouchingTheRepository() {
        IssueCreationDto dto = validDto().toBuilder()
                .title("  ")
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isInstanceOf(ConstraintViolationException.class);

        verify(issueRepository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addIssue_rejectsABlankDescription() {
        IssueCreationDto dto = validDto().toBuilder()
                .description("   ")
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isInstanceOf(ConstraintViolationException.class);

        verify(issueRepository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addIssue_rejectsADescriptionUnderFiveCharacters() {
        // The message claimed a minimum of ten while the constraint said five. The constraint
        // never ran, so the two had never been compared against a real request.
        IssueCreationDto dto = validDto().toBuilder()
                .description("wet")
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addIssue_rejectsAMissingType() {
        IssueCreationDto dto = validDto().toBuilder()
                .type(null)
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addIssue_rejectsATitleOverTheColumnWidth() {
        IssueCreationDto dto = validDto().toBuilder()
                .title("x".repeat(256))
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addIssue_acceptsATitleOfTwoHundredAndFiftyFiveCharacters() {
        // The old cap was 50 while the column has always been VARCHAR(255), and the cap never
        // ran, so longer titles have been accepted for as long as the endpoint existed. Failing
        // past validation means it reached the task lookup, which is mocked empty here; what
        // matters is that it is not a constraint failure.
        IssueCreationDto dto = validDto().toBuilder()
                .title("x".repeat(255))
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addIssue_acceptsALongDescription() {
        // The column is TEXT and the 500 cap never ran, so descriptions past it have been
        // accepted all along; enforcing the old figure would start refusing them.
        IssueCreationDto dto = validDto().toBuilder()
                .description("x".repeat(1500))
                .build();

        assertThatThrownBy(() -> service.addIssue(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }
}
