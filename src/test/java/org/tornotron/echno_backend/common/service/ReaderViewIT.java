package org.tornotron.echno_backend.common.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.issue.dto.IssueDto;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.task.dto.TaskDto;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;

/**
 * What a client or owner sees of the people, files and issues on a task, a project, a WBS element and
 * an organization, decided by the real engine from the starting roles' own grants, against what a
 * member of staff sees. The records are built here in full, as the mappers give them, so each check
 * names exactly what the view takes away.
 */
@Import({DocumentsAccess.class})
class ReaderViewIT extends RoleAssignmentITSupport {

    @Autowired
    private AccessService access;

    @Autowired
    private EmployeeRepository employees;

    private final UserContextService userContext = mock(UserContextService.class);
    private ReaderView view;

    private Project theirs;
    private Project another;

    @BeforeEach
    void twoProjects() {
        reconciler.ensureStartingRoles(organization.getId());
        theirs = fixtures.project(organization, "Theirs " + System.nanoTime());
        another = fixtures.project(organization, "Another " + System.nanoTime());
        flush();
        view = new ReaderView(access, new CurrentEmployeeService(userContext, employees), employees);
    }

    @Test
    void aClientReadingATaskSeesItsPeopleInSummaryOnlyTheSharedFilesAndNoIssues() {
        ReaderView.Reader reader = readerOf(client("client-task"));

        TaskDto seen = reader.task(task(theirs.getId()));

        assertSummaryOf(seen.creator(), 11L);
        assertThat(seen.assignees()).hasSize(2).allSatisfy(person -> assertSummaryOf(person, person.id()));
        assertThat(seen.attachments()).extracting(AttachmentDto::fileName).containsExactly("slab-photo.jpg");
        assertThat(seen.issues()).isEmpty();
        assertThat(seen.title()).isEqualTo("Pour slab");

        // A task on a project the client is not on carries none of its files.
        assertThat(reader.task(task(another.getId())).attachments()).isEmpty();
    }

    @Test
    void aClientReadingAProjectSeesItsTeamInSummaryAndItsTasksTheSameWay() {
        ReaderView.Reader reader = readerOf(client("client-project"));

        ProjectDto seen = reader.project(project(theirs.getId()));

        assertThat(seen.employees()).hasSize(2).allSatisfy(person -> assertSummaryOf(person, person.id()));
        assertThat(seen.attachments()).extracting(AttachmentDto::fileName).containsExactly("slab-photo.jpg");
        assertThat(seen.tasks()).singleElement().satisfies(task -> {
            assertSummaryOf(task.creator(), 11L);
            assertThat(task.issues()).isEmpty();
            assertThat(task.attachments()).extracting(AttachmentDto::fileName).containsExactly("slab-photo.jpg");
        });
        assertThat(reader.people(List.of(person(11L)))).singleElement()
                .satisfies(person -> assertSummaryOf(person, 11L));
    }

    @Test
    void aClientReadingTheScheduleSeesWhoCreatedEachElementInSummary() {
        ReaderView.Reader reader = readerOf(client("client-wbs"));
        WbsElementDto child = WbsElementDto.builder().id(2L).title("Slab").createdBy(person(12L)).build();
        WbsElementDto root = WbsElementDto.builder().id(1L).title("Frame").createdBy(person(11L))
                .children(List.of(child)).build();

        WbsElementDto seen = reader.wbs(root);

        assertSummaryOf(seen.createdBy(), 11L);
        assertSummaryOf(seen.children().getFirst().createdBy(), 12L);
        assertThat(seen.children().getFirst().title()).isEqualTo("Slab");
    }

    @Test
    void staffSeeEveryRecordAsItIs() {
        ReaderView.Reader reader = readerOf(staff("staff"));
        TaskDto task = task(theirs.getId());
        ProjectDto project = project(theirs.getId());

        assertThat(reader.seesEverything()).isTrue();
        assertThat(reader.task(task)).isSameAs(task);
        assertThat(reader.project(project)).isSameAs(project);
        assertThat(reader.task(task).creator().phoneNumber()).isEqualTo("9847012345");
        assertThat(reader.task(task).issues()).hasSize(1);
        assertThat(reader.task(task).attachments()).hasSize(2);
    }

    @Test
    void onlyADirectoryReaderOfTheOrganizationGetsItsRoster() {
        Employee client = client("client-org");
        Employee staff = staff("staff-org");
        flush();
        em.clear();
        Organization loaded = em.find(Organization.class, organization.getId());

        assertThat(view.readsDirectoryOf(loaded, client.getUser().getId())).isFalse();
        assertThat(view.readsDirectoryOf(loaded, staff.getUser().getId())).isTrue();
        assertThat(view.readsDirectoryOf(loaded, Long.MAX_VALUE)).as("not a member").isFalse();
        assertThat(view.readsDirectoryOf(loaded, null)).isFalse();
    }

    @Test
    void aDirectoryReaderKeepsTheRosterWhenTheRequestIsScopedToAnotherOrganization() {
        Employee staff = staff("staff-elsewhere");
        flush();
        Organization elsewhere = fixtures.organization("Elsewhere " + System.nanoTime());
        flush();

        TenantContext.setCurrentOrgId(elsewhere.getId());
        assertThat(view.readsDirectoryOf(organization, staff.getUser().getId())).isTrue();
    }

    @Test
    void aCallerWhoCannotBeResolvedSeesTheLeast() {
        when(userContext.getCurrentUserId()).thenReturn(null);
        assertThat(view.reader()).isEqualTo(ReaderView.Reader.LEAST);

        TenantContext.clear();
        assertThat(view.reader()).isEqualTo(ReaderView.Reader.LEAST);
    }

    // ---------------------------------------------------------------------------------------

    private Employee client(String name) {
        Employee client = employee(name);
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        theirs.getEmployees().add(client);
        em.merge(theirs);
        flush();
        return client;
    }

    private Employee staff(String name) {
        Employee manager = employee(name);
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        flush();
        return manager;
    }

    private ReaderView.Reader readerOf(Employee person) {
        flush();
        when(userContext.getCurrentUserId()).thenReturn(person.getUser().getId());
        return view.reader();
    }

    private static void assertSummaryOf(EmployeeDto person, Long id) {
        assertThat(person.id()).isEqualTo(id);
        assertThat(person.employeeName()).isEqualTo("Person " + id);
        assertThat(person.designation()).isEqualTo("Site Engineer");
        assertThat(person.profilePictureUrl()).isEqualTo("https://files.test/" + id + ".png");
        assertThat(person.organizationId()).isEqualTo(3L);
        assertThat(person.emailAddress()).isNull();
        assertThat(person.phoneNumber()).isNull();
        assertThat(person.address()).isNull();
        assertThat(person.dateOfBirth()).isNull();
        assertThat(person.bloodGroup()).isNull();
        assertThat(person.emergencyContact()).isNull();
        assertThat(person.cvUrl()).isNull();
        assertThat(person.attachments()).isNull();
        assertThat(person.skills()).isNull();
        assertThat(person.employeeId()).isNull();
        assertThat(person.managerName()).isNull();
        assertThat(person.accessRoles()).isNull();
        assertThat(person.salary()).isNull();
    }

    private static EmployeeDto person(Long id) {
        return EmployeeDto.builder()
                .id(id)
                .organizationId(3L)
                .employeeId("EMP-" + id)
                .employeeName("Person " + id)
                .designation("Site Engineer")
                .profilePictureUrl("https://files.test/" + id + ".png")
                .emailAddress("person" + id + "@example.com")
                .phoneNumber("9847012345")
                .address("45 Anna Nagar, Chennai")
                .dateOfBirth(LocalDate.of(1994, 3, 22).atStartOfDay())
                .bloodGroup("O+")
                .emergencyContact("Anita Kumar, 9847098765")
                .cvUrl("https://files.test/cv.pdf")
                .skills(List.of("formwork"))
                .managerName("Priya Nair")
                .attachments(List.of(AttachmentDto.builder().fileName("cv.pdf").build()))
                .build();
    }

    private static List<AttachmentDto> files() {
        return List.of(
                AttachmentDto.builder().fileName("slab-photo.jpg").sharedWithClient(true).build(),
                AttachmentDto.builder().fileName("slab-costs.xlsx").sharedWithClient(false).build());
    }

    private static TaskDto task(Long projectId) {
        IssueDto issue = new IssueDto(5L, "Honeycombing", "Staff discussion", null, null, null, null, null,
                11L, "Person 11", 12L, "Person 12", List.of(), List.of(), 9L, "Pour slab", projectId, null, null,
                null);
        return TaskDto.builder()
                .id(9L)
                .title("Pour slab")
                .projectId(projectId)
                .creator(person(11L))
                .assignees(new LinkedHashSet<>(List.of(person(12L), person(13L))))
                .attachments(files())
                .issues(List.of(issue))
                .build();
    }

    private static ProjectDto project(Long projectId) {
        return ProjectDto.builder()
                .id(projectId)
                .projectName("Tower")
                .employees(List.of(person(11L), person(12L)))
                .attachments(files())
                .tasks(List.of(task(projectId)))
                .build();
    }
}
