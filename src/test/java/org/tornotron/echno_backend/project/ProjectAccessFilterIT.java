package org.tornotron.echno_backend.project;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import org.springframework.test.util.ReflectionTestUtils;
import org.tornotron.echno_backend.project.mapper.ProjectMapper;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import org.tornotron.echno_backend.project.dto.ProjectActivityDto;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.springframework.data.domain.PageRequest;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.finance.ledger.domain.Customer;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessFilter.Links;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.dto.ProjectStatsDto;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.task.enums.TaskStatus;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

/**
 * The project queries admit exactly the projects {@link AccessFilter#admits} does, on CockroachDB, so
 * a list and a check on one project can never disagree. Covers the plain listing, the searched one
 * and the listing of one employee's projects.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// Customer carries Spring Data's AuditingEntityListener, so this slice imports the auditing
// configuration for a handler of its own; without it the listener is configured by whichever earlier
// context last enabled auditing, and a persist fails once the context cache has closed that one.
@Import(JpaAuditingConfig.class)
class ProjectAccessFilterIT extends AbstractIntegrationTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private ProjectRepository projects;

    private Organization mine;
    private Project first;
    private Project second;
    private Employee member;
    private Employee colleague;
    private Customer customer;
    private List<Project> all;

    @BeforeEach
    void someProjects() {
        AccessFixtures fixtures = new AccessFixtures(em);
        mine = fixtures.organization("Filter " + System.nanoTime());
        Organization theirs = fixtures.organization("Filter other " + System.nanoTime());
        member = fixtures.employee(mine, "member-" + System.nanoTime());
        colleague = fixtures.employee(mine, "colleague-" + System.nanoTime());
        customer = fixtures.customer(mine, "C" + System.nanoTime());
        first = project(mine, "First", null, colleague);
        second = project(mine, "Second", null);
        all = List.of(
                first,
                second,
                project(mine, "With the member", null, member),
                // Two matching members must still list the project once.
                project(mine, "With the member and a colleague", null, member, colleague),
                project(mine, "For the customer", customer.getId()),
                project(mine, "For the customer, with the member", customer.getId(), member),
                // Another organization's project, with the same member, so only the organization tells them apart.
                project(theirs, "Theirs", null, member));
        em.flush();
        em.clear();
    }

    @Test
    void everyKindOfFilterAdmitsTheSameProjectsInTheQueryAsInMemory() {
        Long org = mine.getId();
        Long withMember = idOf("With the member");
        Map<String, AccessFilter> filters = Map.of(
                "all", AccessFilter.all(org),
                "none", AccessFilter.none(org),
                "one project", new AccessFilter(org, false, Set.of(first.getId()), null, null),
                "their team", new AccessFilter(org, false, null, team(), null),
                "their customer", new AccessFilter(org, false, null, client(), null),
                "team on one project", new AccessFilter(org, false, null, null, Map.of(withMember, team())),
                "customer on a project that has none", new AccessFilter(org, false, null, null,
                        Map.of(second.getId(), client())),
                "an owner, which no project has", new AccessFilter(org, false, null,
                        new Links(Set.of(member.getId()), null, null, null), null),
                "a mix", new AccessFilter(org, false, Set.of(second.getId()), client(),
                        Map.of(withMember, team())));

        filters.forEach((name, filter) -> {
            Set<String> expected = names(all.stream().filter(project -> filter.admits(factsOf(project))).toList());

            assertThat(names(projects.findAll(ProjectAccess.admittedBy(filter), PageRequest.of(0, 50)).getContent()))
                    .as(name).isEqualTo(expected);
            assertThat(projects.count(ProjectAccess.admittedBy(filter)))
                    .as("%s, counted", name).isEqualTo(expected.size());
            assertThat(names(projects.findAll(ProjectService.named("%with%").and(ProjectAccess.admittedBy(filter)))))
                    .as("%s, searched", name)
                    .isEqualTo(expected.stream().filter(n -> n.toLowerCase().contains("with")).collect(Collectors.toSet()));
            assertThat(names(projects.findAll(ProjectService.withMember(member.getId())
                    .and(ProjectAccess.admittedBy(filter)))))
                    .as("%s, the member's projects", name)
                    .isEqualTo(expected.stream().filter(n -> n.contains("member")).collect(Collectors.toSet()));
        });
    }

    @Test
    void aFilterThatAdmitsSomethingIsNotTrivial() {
        // Guards the test above from passing on filters that all happen to admit nothing.
        AccessFilter mix = new AccessFilter(mine.getId(), false, Set.of(second.getId()), client(),
                Map.of(idOf("With the member"), team()));
        assertThat(names(all.stream().filter(project -> mix.admits(factsOf(project))).toList()))
                .containsExactlyInAnyOrder("Second", "With the member", "For the customer",
                        "For the customer, with the member");
    }

    /**
     * #1130: the project figures are counted over the listing's own access condition, so a caller
     * limited to one project gets that project's figures, one who may read none gets zeros, and
     * another organization's projects and team members never count.
     */
    @Test
    void statsCountOnlyTheProjectsTheFilterAdmits() {
        Project withMember = em.find(Project.class, idOf("With the member"));
        Project firstProject = em.find(Project.class, first.getId());
        Project secondProject = em.find(Project.class, second.getId());
        firstProject.setStatus(ProjectCreationStatus.open);
        firstProject.setProjectCity(" Chennai ");
        secondProject.setStatus(ProjectCreationStatus.approved);
        secondProject.setProjectCity("chennai");
        withMember.setStatus(ProjectCreationStatus.completed);
        withMember.setProjectCity("Coimbatore");
        task(firstProject, 50.0);
        task(firstProject, 100.0);
        task(firstProject, null);
        em.flush();
        em.clear();
        Long org = mine.getId();

        ProjectStatsDto everything = ProjectStats.of(em, ProjectAccess.admittedBy(AccessFilter.all(org)));
        assertThat(everything.total()).as("their project is not counted").isEqualTo(6);
        assertThat(everything.byStatus()).containsEntry("open", 1L).containsEntry("approved", 1L)
                .containsEntry("completed", 1L).containsEntry("onHold", 0L)
                .hasSize(ProjectCreationStatus.values().length);
        assertThat(everything.active()).isEqualTo(2);
        assertThat(everything.completed()).isEqualTo(1);
        assertThat(everything.cities()).as("one Chennai however it is spelt, and Coimbatore").isEqualTo(2);
        assertThat(everything.workforce()).as("the member and the colleague, once each").isEqualTo(2);
        assertThat(everything.averageProgress()).as("75 on the first project, 0 on the other five").isEqualTo(12.5);
        assertThat(everything.teams()).as("only projects with somebody on them").isEqualTo(4);
        assertThat(everything.withEndDate()).isZero();
        assertThat(everything.endingLater()).isZero();
        assertThat(everything.taskCompletion()).as("one of the first project's three tasks is at 100")
                .isEqualTo(33.3);

        ProjectStatsDto one = ProjectStats.of(em,
                ProjectAccess.admittedBy(new AccessFilter(org, false, Set.of(first.getId()), null, null)));
        assertThat(one.total()).isEqualTo(1);
        assertThat(one.active()).isEqualTo(1);
        assertThat(one.cities()).isEqualTo(1);
        assertThat(one.workforce()).isEqualTo(1);
        assertThat(one.averageProgress()).isEqualTo(75.0);

        ProjectStatsDto none = ProjectStats.of(em, ProjectAccess.admittedBy(AccessFilter.none(org)));
        assertThat(none.total()).isZero();
        assertThat(none.workforce()).isZero();
        assertThat(none.averageProgress()).isNull();
        assertThat(none.teams()).isZero();
        assertThat(none.taskCompletion()).isNull();
    }

    /**
     * #1130: projects started and completed are counted by month, or by week of a month, over the
     * same condition, so another organization's projects never count.
     */
    @Test
    void activityCountsOnlyTheProjectsTheFilterAdmits() {
        Project one = em.find(Project.class, first.getId());
        one.setStartDate(LocalDateTime.of(2025, 3, 9, 9, 0));
        one.setEndDate(LocalDateTime.of(2025, 4, 30, 9, 0));
        one.setStatus(ProjectCreationStatus.completed);
        Project two = em.find(Project.class, second.getId());
        two.setStartDate(LocalDateTime.of(2025, 3, 29, 9, 0));
        em.flush();
        em.clear();
        Long org = mine.getId();

        ProjectActivityDto year = ProjectStats.activity(em,
                ProjectAccess.admittedBy(AccessFilter.all(org)), 2025, null, 2026, ZoneOffset.UTC);
        assertThat(year.buckets()).hasSize(12);
        assertThat(year.buckets().get(2).started()).isEqualTo(2);
        assertThat(year.buckets().get(3).completed()).isEqualTo(1);
        assertThat(year.years()).startsWith(2026).contains(2025);

        ProjectActivityDto march = ProjectStats.activity(em,
                ProjectAccess.admittedBy(AccessFilter.all(org)), 2025, 3, 2026, ZoneOffset.UTC);
        assertThat(march.buckets()).extracting(ProjectActivityDto.Bucket::started)
                .containsExactly(0L, 1L, 0L, 0L, 1L);

        ProjectActivityDto none = ProjectStats.activity(em,
                ProjectAccess.admittedBy(AccessFilter.none(org)), 2025, null, 2026, ZoneOffset.UTC);
        assertThat(none.buckets()).allSatisfy(bucket -> assertThat(bucket.started()).isZero());
        assertThat(none.years()).containsExactly(2026);
    }

    /** #1130: the summary listing narrows to one status within what the caller may read. */
    @Test
    void theSummaryListingNarrowsToAStatusWithinTheAccessFilter() {
        em.find(Project.class, first.getId()).setStatus(ProjectCreationStatus.onHold);
        em.find(Project.class, second.getId()).setStatus(ProjectCreationStatus.onHold);
        em.flush();
        em.clear();
        ProjectAccess access = mock(ProjectAccess.class);
        ProjectService service = mock(ProjectService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "projectAccess", access);
        ReflectionTestUtils.setField(service, "repository", projects);
        ReflectionTestUtils.setField(service, "projectMapper", mock(ProjectMapper.class));
        Long org = mine.getId();

        when(access.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(org));
        assertThat(service.getProjectsSummaryPaginated(0, 20, null, ProjectCreationStatus.onHold)
                .getTotalElements()).isEqualTo(2);
        assertThat(service.getProjectsSummaryPaginated(0, 20, null, ProjectCreationStatus.cancelled)
                .getTotalElements()).isZero();

        when(access.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(org, false, Set.of(first.getId()), null, null));
        assertThat(service.getProjectsSummaryPaginated(0, 20, null, ProjectCreationStatus.onHold)
                .getTotalElements()).isEqualTo(1);
    }

    private void task(Project project, Double progress) {
        Task task = new Task();
        task.setTitle(project.getProjectName() + " task " + System.nanoTime());
        task.setOrganization(project.getOrganization());
        task.setCreator(colleague);
        task.setProject(project);
        task.setStatus(TaskStatus.upcoming);
        task.setProgress(progress);
        em.persist(task);
    }

    private Links team() {
        return new Links(null, Set.of(member.getId()), null, null);
    }

    private Links client() {
        return new Links(null, null, Set.of(customer.getId()), null);
    }

    private Long idOf(String name) {
        return all.stream().filter(project -> project.getProjectName().equals(name)).findFirst().orElseThrow().getId();
    }

    /** The facts the service states for a project, from what was persisted. */
    private RecordFacts factsOf(Project project) {
        return ProjectAccess.facts(project.getOrganization().getId(), project);
    }

    private static Set<String> names(List<Project> projects) {
        return projects.stream().map(Project::getProjectName).collect(Collectors.toSet());
    }

    private Project project(Organization org, String name, UUID customerId, Employee... team) {
        Project project = new Project();
        project.setOrganization(org);
        project.setProjectName(name);
        project.setCustomerId(customerId);
        project.setEmployees(new java.util.ArrayList<>(List.of(team)));
        em.persist(project);
        return project;
    }
}
