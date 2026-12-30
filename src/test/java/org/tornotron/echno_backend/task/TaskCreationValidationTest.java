package org.tornotron.echno_backend.task;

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
import org.tornotron.echno_backend.category.CategoryRepository;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.dto.TaskCreationDto;
import org.tornotron.echno_backend.task.mapper.TaskMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import org.tornotron.echno_backend.common.payload.PayloadValidator;

/**
 * Both task controllers take the create payload as the JSON string part of a multipart request
 * and deserialize it by hand, so Spring never binds a bean and never validates one. The
 * constraints on {@link TaskCreationDto} were therefore decorative, while the endpoints
 * documented a 400 for a field that failed validation. These pin that the service runs them
 * itself, and that a rejected payload never reaches the repository.
 *
 * <p>A real Hibernate Validator with mocked collaborators: whether the constraints fire needs a
 * genuine validator, but no Spring context.
 */
@ExtendWith(MockitoExtension.class)
class TaskCreationValidationTest {

    private static ValidatorFactory factory;
    private Validator validator;

    @Mock
    private TaskRepository taskRepository;
    @Mock
    private EmployeeRepository employeeRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private CurrentEmployeeService currentEmployeeService;
    @Mock
    private TaskMapper taskMapper;

    private TaskService service;

    @BeforeEach
    void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
        service = new TaskService(taskRepository, employeeRepository, projectRepository,
                categoryRepository, attachmentService, currentEmployeeService, taskMapper,
                new PayloadValidator(validator),
                org.mockito.Mockito.mock(org.tornotron.echno_backend.project.ProjectCompletion.class),
                TaskAccessStubs.allowingEverything(), org.mockito.Mockito.mock(org.tornotron.echno_backend.clientremark.service.ClientRemarkGate.class), new org.tornotron.echno_backend.support.StaffReaderView());
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.close();
        }
    }

    private TaskCreationDto validDto() {
        TaskCreationDto dto = TaskCreationDto.builder()
                .title("Pour foundation slab, block A")
                .status("upcoming")
                .projectId(42L)
                .categoryId(3L)
                .progress(0.0)
                .assigneeIds(List.of(7L))
                .tags(List.of("concrete"))
                .startDate(java.time.LocalDateTime.of(2026, 9, 5, 8, 0))
                .endDate(java.time.LocalDateTime.of(2026, 9, 7, 17, 0))
                .build();
        return dto;
    }

    @Test
    void addTask_rejectsAMissingStartDate() {
        TaskCreationDto dto = validDto().toBuilder()
                .startDate(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
        verify(taskRepository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addTask_rejectsAMissingEndDate() {
        TaskCreationDto dto = validDto().toBuilder()
                .endDate(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_rejectsAnEndBeforeTheStart() {
        TaskCreationDto dto = validDto().toBuilder()
                .endDate(java.time.LocalDateTime.of(2026, 9, 1, 17, 0))
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class)
                .hasMessageContaining("before the start date");
        verify(taskRepository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addTask_acceptsAOneDayTask() {
        TaskCreationDto valid = validDto();
        TaskCreationDto dto = valid.toBuilder()
                .endDate(valid.startDate())
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class)
                .isNotInstanceOf(org.tornotron.echno_backend.common.exception.InvalidRequestException.class);
    }

    @Test
    void addTask_rejectsABlankTitle_beforeTouchingTheRepository() {
        TaskCreationDto dto = validDto().toBuilder()
                .title("  ")
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);

        verify(taskRepository, never()).save(ArgumentMatchers.any());
    }

    @Test
    void addTask_rejectsATitleUnderThreeCharacters() {
        TaskCreationDto dto = validDto().toBuilder()
                .title("ab")
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_rejectsATitleOverTheColumnWidth() {
        TaskCreationDto dto = validDto().toBuilder()
                .title("x".repeat(256))
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_rejectsAMissingProjectId() {
        TaskCreationDto dto = validDto().toBuilder()
                .projectId(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_rejectsAMissingCategoryId() {
        TaskCreationDto dto = validDto().toBuilder()
                .categoryId(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_rejectsAMissingStatus() {
        // Without this the status went straight into TaskStatus.valueOf and raised a
        // NullPointerException, which the handler reports as a 500.
        TaskCreationDto dto = validDto().toBuilder()
                .status(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_acceptsATaskWithNoAssigneesAndNoTags() {
        // Both were @NotNull, which contradicted the service's own handling: it has always
        // skipped an absent or empty list. Failing past validation means it reached the tenant
        // lookup, which is mocked empty here; what matters is that it is not a constraint failure.
        TaskCreationDto dto = validDto().toBuilder()
                .assigneeIds(null)
                .tags(null)
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void addTask_acceptsATitleOfTwoHundredAndFiftyFiveCharacters() {
        // The old cap was 50 while the column has always been VARCHAR(255), and the cap never
        // ran, so titles longer than 50 have been accepted for as long as the endpoint existed.
        TaskCreationDto dto = validDto().toBuilder()
                .title("x".repeat(255))
                .build();

        assertThatThrownBy(() -> service.addTask(dto, null))
                .isNotInstanceOf(ConstraintViolationException.class);
    }
}
