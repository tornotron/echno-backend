package org.tornotron.echno_backend.task;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Spy;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.category.CategoryRepository;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectCompletion;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.mapper.TaskMapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * A change to a task keeps both of its dates and keeps the end on or after the start (ClickUp
 * 14zdkkvzx56). Only the web form checked this, so a task changed any other way could leave the
 * Schedule tab counting a task its chart could not draw.
 */
@ExtendWith(MockitoExtension.class)
class TaskUpdateDatesTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 3, 1, 9, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 3, 10, 17, 0);

    @Mock private TaskRepository taskRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private ProjectRepository projectRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private AttachmentService attachmentService;
    @Mock private CurrentEmployeeService currentEmployeeService;
    @Mock private TaskMapper taskMapper;
    @Mock private PayloadValidator payloadValidator;
    @Mock private ProjectCompletion projectCompletion;
    @Mock private TaskAccess taskAccess;

    @Mock private org.tornotron.echno_backend.clientremark.service.ClientRemarkGate clientRemarkGate;
    @Spy private org.tornotron.echno_backend.common.service.ReaderView readerView = new org.tornotron.echno_backend.support.StaffReaderView();
    @InjectMocks private TaskService service;

    private Task task;

    @BeforeEach
    void setUp() {
        TaskAccessStubs.allowEverything(taskAccess);
        TenantContext.setCurrentOrgId(5L);
        Project project = new Project();
        project.setId(3L);
        task = new Task();
        task.setProject(project);
        task.setStartDate(START);
        task.setEndDate(END);
        lenient().when(taskRepository.findByIdAndOrganization_Id(any(), any())).thenReturn(Optional.of(task));
        lenient().when(taskRepository.save(any(Task.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(taskRepository.findByProject_Id(any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void update(String key, Object value) {
        Map<String, Object> updates = new HashMap<>();
        updates.put(key, value);
        service.partialUpdateATask(updates, 1L, null, "TASK");
    }

    @Test
    void anEndMovedBeforeTheStartIsRefused() {
        assertThatThrownBy(() -> update("endDate", "2026-02-20T17:00:00"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("before the start date");
        verify(taskRepository, never()).save(any());
    }

    @Test
    void aStartMovedAfterTheEndIsRefused() {
        assertThatThrownBy(() -> update("startDate", "2026-03-20T09:00:00"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void aDateCannotBeRemoved() {
        assertThatThrownBy(() -> update("endDate", null))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("cannot be cleared");
    }

    @Test
    void movingBothDatesTogetherIsAccepted() {
        Map<String, Object> updates = new HashMap<>();
        updates.put("startDate", "2026-04-01T09:00:00");
        updates.put("endDate", "2026-04-05T17:00:00");

        service.partialUpdateATask(updates, 1L, null, "TASK");

        assertThat(task.getStartDate()).isEqualTo(LocalDateTime.of(2026, 4, 1, 9, 0));
        assertThat(task.getEndDate()).isEqualTo(LocalDateTime.of(2026, 4, 5, 17, 0));
    }

    @Test
    void anOlderTaskWithoutDatesMustBeGivenBoth() {
        task.setStartDate(null);
        task.setEndDate(null);

        assertThatThrownBy(() -> update("startDate", "2026-04-01T09:00:00"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("both a start date and an end date");
    }

    @Test
    void anOlderTaskWithoutDatesCanStillBeRenamed() {
        task.setStartDate(null);
        task.setEndDate(null);

        update("title", "Shuttering, block B");

        assertThat(task.getTitle()).isEqualTo("Shuttering, block B");
    }
}
