package org.tornotron.echno_backend.common.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.mapper.AttachmentMapper;
import org.tornotron.echno_backend.common.mapper.AttachmentMapperImpl;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.issue.IssueRepository;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.task.TaskRepository;
import org.tornotron.echno_backend.task.enums.TaskStatus;
import org.tornotron.echno_backend.user.UserRepository;

/**
 * A client or owner reads only the files shared with the client, on the projects they reach; staff read
 * every file (#1144, part 2 of #1105). Against a real CockroachDB, with the reach the engine would give
 * stood in: {@code ClientProjectScopeIT} checks the engine gives a client their own projects only.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ClientDocumentsIT extends AbstractIntegrationTest {

    private static final String PROJECT_FILES = "PROJECT_ATTACHMENTS";
    private static final String TASK_FILES = "TASK_ATTACHMENTS";

    @Autowired
    private EntityManager em;

    @Autowired
    private AttachmentRepository repository;

    private final CallerAccess access = mock(CallerAccess.class);
    private AttachmentService attachments;
    private ClientDocuments documents;

    private Organization organization;
    private Project theirs;
    private Project another;
    private Task theirTask;

    @BeforeEach
    void filesOnTwoProjects() {
        AccessFixtures fixtures = new AccessFixtures(em);
        organization = fixtures.organization("Documents " + System.nanoTime());
        theirs = fixtures.project(organization, "Theirs");
        another = fixtures.project(organization, "Another");
        Employee creator = fixtures.employee(organization, "creator-" + System.nanoTime());
        theirTask = new Task();
        theirTask.setTitle("Pour slab");
        theirTask.setStatus(TaskStatus.upcoming);
        theirTask.setCreator(creator);
        theirTask.setProject(theirs);
        theirTask.setOrganization(organization);
        theirTask.setAssignees(new HashSet<>());
        em.persist(theirTask);
        em.flush();
        TenantContext.setCurrentOrgId(organization.getId());

        FileStorageService storage = mock(FileStorageService.class);
        when(storage.generateDownloadUrl(anyString(), any())).thenReturn("https://files.test/x");
        AttachmentMapper mapper = new AttachmentMapperImpl();
        ReflectionTestUtils.setField(mapper, "fileStorageService", storage);
        attachments = new AttachmentService(repository, storage, mock(ProjectRepository.class),
                mock(TaskRepository.class), mock(IssueRepository.class), mock(UserRepository.class),
                mock(AttendanceRepository.class), mock(TenantEntityHelper.class), mapper, org.mockito.Mockito.mock(org.tornotron.echno_backend.clientremark.service.ClientRemarkGate.class));
        documents = new ClientDocuments(attachments, repository, mapper, access);

        file(PROJECT_FILES, theirs, null, "drawings.pdf", true);
        file(PROJECT_FILES, theirs, null, "contract.pdf", false);
        file(PROJECT_FILES, another, null, "another-drawings.pdf", true);
        file(TASK_FILES, null, theirTask, "slab-photo.jpg", true);
        file(TASK_FILES, null, theirTask, "slab-costs.xlsx", false);
        em.flush();
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void aClientReadsOnlyTheSharedFilesOfTheirProject() {
        reaching(new ProjectReach(false, Set.of(theirs.getId())));

        assertThat(names(documents.readable(PROJECT_FILES, theirs.getId()))).containsExactly("drawings.pdf");
        assertThat(names(documents.readable(TASK_FILES, theirTask.getId()))).containsExactly("slab-photo.jpg");
        assertThat(documents.readable(PROJECT_FILES, another.getId())).isEmpty();
    }

    @Test
    void aClientOnNoProjectReadsNothing() {
        reaching(ProjectReach.none());

        assertThat(documents.readable(PROJECT_FILES, theirs.getId())).isEmpty();
        assertThat(documents.readable(TASK_FILES, theirTask.getId())).isEmpty();
    }

    @Test
    void staffReadEveryFileAsBefore() {
        reaching(ProjectReach.all());

        assertThat(names(documents.readable(PROJECT_FILES, theirs.getId())))
                .containsExactlyInAnyOrder("drawings.pdf", "contract.pdf");
        assertThat(names(documents.readable(TASK_FILES, theirTask.getId())))
                .containsExactlyInAnyOrder("slab-photo.jpg", "slab-costs.xlsx");
    }

    @Test
    void sharingAFileShowsItToTheClientAndUnsharingHidesItAgain() {
        Long contract = repository.findByEntityTypeAndEntityId(PROJECT_FILES, theirs.getId()).stream()
                .filter(file -> file.getOriginalFilename().equals("contract.pdf"))
                .findFirst().orElseThrow().getId();
        reaching(new ProjectReach(false, Set.of(theirs.getId())));

        assertThat(attachments.setSharedWithClient(contract, true).sharedWithClient()).isTrue();
        em.flush();
        assertThat(names(documents.readable(PROJECT_FILES, theirs.getId())))
                .containsExactlyInAnyOrder("drawings.pdf", "contract.pdf");

        attachments.setSharedWithClient(contract, false);
        em.flush();
        assertThat(names(documents.readable(PROJECT_FILES, theirs.getId()))).containsExactly("drawings.pdf");
    }

    @Test
    void aProjectsDetailsCarryOnlyTheSharedFilesForAClient() {
        AttachmentDto shared = AttachmentDto.builder()
                .fileName("drawings.pdf")
                .sharedWithClient(true)
                .build();
        AttachmentDto unshared = AttachmentDto.builder()
                .fileName("contract.pdf")
                .sharedWithClient(false)
                .build();
        List<AttachmentDto> both = List.of(shared, unshared);
        ProjectReach client = new ProjectReach(false, Set.of(theirs.getId()));

        assertThat(names(ClientDocuments.visible(both, theirs.getId(), client))).containsExactly("drawings.pdf");
        assertThat(ClientDocuments.visible(both, another.getId(), client)).isEmpty();
        assertThat(ClientDocuments.visible(both, theirs.getId(), ProjectReach.all())).isSameAs(both);
    }

    private void reaching(ProjectReach reach) {
        when(access.projectsReached(DocumentsAccess.AREA, "read")).thenReturn(reach);
    }

    private void file(String entityType, Project project, Task task, String name, boolean shared) {
        Attachment file = new Attachment();
        file.setEntityType(entityType);
        file.setEntityId(project != null ? project.getId() : task.getId());
        file.setProject(project);
        file.setTask(task);
        file.setOrganization(organization);
        file.setStorageKey("documents/" + name);
        file.setOriginalFilename(name);
        file.setContentType("application/octet-stream");
        file.setFileSize(10L);
        file.setSharedWithClient(shared);
        em.persist(file);
    }

    private static List<String> names(List<AttachmentDto> files) {
        return files.stream().map(AttachmentDto::fileName).toList();
    }
}
