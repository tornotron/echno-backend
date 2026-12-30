package org.tornotron.echno_backend.task;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import java.util.Optional;
import org.springframework.test.util.ReflectionTestUtils;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import java.time.LocalDateTime;
import org.tornotron.echno_backend.task.dto.TaskStatsDto;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessFilter.Links;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.task.enums.TaskStatus;

/**
 * The task query admits exactly the tasks {@link AccessFilter#admits} does, on CockroachDB, so a list
 * and a check on one task can never disagree, and a task with several assignees is one row of a page.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class TaskAccessFilterIT extends AbstractIntegrationTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private TaskRepository tasks;

    private Organization mine;
    private Project first;
    private Project second;
    private Project theirProject;
    private Employee me;
    private List<Task> all;

    @BeforeEach
    void someTasks() {
        AccessFixtures fixtures = new AccessFixtures(em);
        mine = fixtures.organization("Filter " + System.nanoTime());
        Organization theirs = fixtures.organization("Filter other " + System.nanoTime());
        first = fixtures.project(mine, "First");
        second = fixtures.project(mine, "Second");
        theirProject = fixtures.project(theirs, "Theirs");
        me = fixtures.employee(mine, "me-" + System.nanoTime());
        Employee someoneElse = fixtures.employee(mine, "manager-" + System.nanoTime());
        Employee another = fixtures.employee(mine, "another-" + System.nanoTime());
        Employee theirs1 = fixtures.employee(theirs, "their-manager-" + System.nanoTime());
        all = List.of(
                task(mine, "On first", first, someoneElse, Set.of()),
                task(mine, "On second", second, someoneElse, Set.of(another)),
                task(mine, "Created by me on second", second, me, Set.of()),
                task(mine, "Assigned to me and another on second", second, someoneElse, Set.of(me, another)),
                task(mine, "Assigned to me on first", first, someoneElse, Set.of(me)),
                // Another organization's task, on a project whose rows a filter of mine could be confused with.
                task(theirs, "Theirs", theirProject, theirs1, Set.of()));
        em.flush();
        em.clear();
    }

    @Test
    void everyKindOfFilterAdmitsTheSameTasksInTheQueryAsInMemory() {
        Long org = mine.getId();
        Map<String, AccessFilter> filters = Map.of(
                "all", AccessFilter.all(org),
                "none", AccessFilter.none(org),
                "one project", new AccessFilter(org, false, Set.of(first.getId()), null, null),
                "their own", new AccessFilter(org, false, null, owned(), null),
                "assigned to them", new AccessFilter(org, false, null, assigned(), null),
                "assigned to them on one project", new AccessFilter(org, false, null, null,
                        Map.of(second.getId(), assigned())),
                "a vendor, which no task has", new AccessFilter(org, false, null,
                        new Links(null, null, null, Set.of(me.getId())), null),
                "a mix", new AccessFilter(org, false, Set.of(first.getId()), owned(),
                        Map.of(second.getId(), assigned())));

        filters.forEach((name, filter) -> {
            Set<String> expected = all.stream()
                    .filter(task -> filter.admits(TaskAccess.facts(task)))
                    .map(Task::getTitle)
                    .collect(Collectors.toSet());
            Page<Task> page = tasks.findAll(TaskAccess.admittedBy(filter), PageRequest.of(0, 50));
            List<String> listed = page.stream().map(Task::getTitle).toList();

            assertThat(new HashSet<>(listed)).as(name).isEqualTo(expected);
            assertThat(listed).as("%s lists each task once", name).doesNotHaveDuplicates();
            assertThat(page.getTotalElements()).as("%s counts each task once", name).isEqualTo(expected.size());
            assertThat(listed).as(name).doesNotContain("Theirs");
        });
    }

    @Test
    void aFilterThatAdmitsSomethingIsNotTrivial() {
        // Guards the test above from passing on filters that all happen to admit nothing.
        AccessFilter mix = new AccessFilter(mine.getId(), false, Set.of(first.getId()), owned(),
                Map.of(second.getId(), assigned()));
        assertThat(all.stream().filter(task -> mix.admits(TaskAccess.facts(task))).map(Task::getTitle))
                .containsExactlyInAnyOrder("On first", "Created by me on second",
                        "Assigned to me and another on second", "Assigned to me on first");
    }

    /**
     * #1130: the task counts cover the tasks the filter admits, and never another organization's.
     */
    @Test
    void statsCountOnlyTheTasksTheFilterAdmits() {
        TaskAccess access = mock(TaskAccess.class);
        CurrentEmployeeService caller = mock(CurrentEmployeeService.class);
        Employee current = new Employee();
        current.setId(me.getId());
        when(caller.currentEmployee()).thenReturn(Optional.of(current));
        TaskService service = new TaskService(tasks, null, null, null, null, caller, null, null, null, access, org.mockito.Mockito.mock(org.tornotron.echno_backend.clientremark.service.ClientRemarkGate.class), new org.tornotron.echno_backend.support.StaffReaderView());
        ReflectionTestUtils.setField(service, "entityManager", em);
        Long org = mine.getId();
        Task onFirst = em.find(Task.class, idOf("On first"));
        onFirst.setStatus(TaskStatus.completed);
        onFirst.setEndDate(LocalDateTime.now().minusDays(3));
        Task onSecond = em.find(Task.class, idOf("On second"));
        onSecond.setStatus(TaskStatus.onGoing);
        onSecond.setEndDate(LocalDateTime.now().minusDays(3));
        em.flush();

        when(access.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(org));
        TaskStatsDto everything = service.getTaskStats(null, null, false);
        assertThat(everything.total()).isEqualTo(5);
        assertThat(everything.byStatus()).containsEntry("completed", 1L).containsEntry("onGoing", 1L)
                .containsEntry("upcoming", 3L).containsEntry("onHold", 0L);
        assertThat(everything.active()).isEqualTo(4);
        assertThat(everything.overdue()).as("the completed one is not overdue").isEqualTo(1);
        assertThat(service.getTaskStats(null, null, true).total()).as("the two assigned to me").isEqualTo(2);
        assertThat(service.getTaskStats(first.getId(), null, false).total()).isEqualTo(2);
        assertThat(service.getTaskStats(null, "created by me", false).total()).isEqualTo(1);

        when(access.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(org, false, Set.of(first.getId()), null, null));
        assertThat(service.getTaskStats(null, null, false).total()).isEqualTo(2);

        when(access.filter(AccessPermission.READ)).thenReturn(AccessFilter.none(org));
        TaskStatsDto none = service.getTaskStats(null, null, false);
        assertThat(none.total()).isZero();
        assertThat(none.overdue()).isZero();
    }

    @Test
    void statsCountATaskAtFullProgressAsCompletedAndNeverAsOverdue() {
        TaskAccess access = mock(TaskAccess.class);
        TaskService service = new TaskService(tasks, null, null, null, null, mock(CurrentEmployeeService.class),
                null, null, null, access, org.mockito.Mockito.mock(org.tornotron.echno_backend.clientremark.service.ClientRemarkGate.class), new org.tornotron.echno_backend.support.StaffReaderView());
        ReflectionTestUtils.setField(service, "entityManager", em);
        when(access.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(mine.getId()));
        // Status completed; full progress only; both; part done; no progress recorded.
        pastDue("On first", TaskStatus.completed, 40.0);
        pastDue("On second", TaskStatus.onGoing, 100.0);
        pastDue("Created by me on second", TaskStatus.completed, 100.0);
        pastDue("Assigned to me and another on second", TaskStatus.onGoing, 99.0);
        pastDue("Assigned to me on first", TaskStatus.upcoming, null);
        em.flush();

        TaskStatsDto stats = service.getTaskStats(null, null, false);

        assertThat(stats.completed()).isEqualTo(3);
        assertThat(stats.overdue()).isEqualTo(2);
    }

    private void pastDue(String title, TaskStatus status, Double progress) {
        Task task = em.find(Task.class, idOf(title));
        task.setStatus(status);
        task.setProgress(progress);
        task.setEndDate(LocalDateTime.now().minusDays(3));
    }

    private Long idOf(String title) {
        return em.createQuery("select t.id from Task t where t.title = :title and t.organization.id = :org", Long.class)
                .setParameter("title", title).setParameter("org", mine.getId()).getSingleResult();
    }

    /**
     * The report narrowed to some projects lists and counts the tasks on those projects of this
     * organization only (#1105): another project's tasks stay out, and so does another organization's
     * project, even when its id is passed.
     */
    @Test
    void theReportOnSomeProjectsListsAndCountsTheirTasksOnly() {
        var onFirst = TaskService.onProjects(mine.getId(), Set.of(first.getId(), theirProject.getId()));

        assertThat(tasks.findAll(onFirst, PageRequest.of(0, 50)).stream().map(Task::getTitle))
                .containsExactlyInAnyOrder("On first", "Assigned to me on first");
        assertThat(new TaskStageCounter(tasks).count(onFirst))
                .containsEntry("NOT_STARTED", 2L).containsEntry("IN_PROGRESS", 0L).containsEntry("COMPLETED", 0L);
        assertThat(tasks.count(TaskService.onProjects(mine.getId(), Set.of()))).isZero();
        assertThat(tasks.count(TaskService.onProjects(mine.getId(), Set.of(theirProject.getId())))).isZero();
    }

    private Links owned() {
        return new Links(Set.of(me.getId()), null, null, null);
    }

    private Links assigned() {
        return new Links(null, Set.of(me.getId()), null, null);
    }

    /** A task named by its title. */
    private Task task(Organization org, String title, Project project, Employee creator, Set<Employee> assignees) {
        Task task = new Task();
        task.setTitle(title);
        task.setStatus(TaskStatus.upcoming);
        task.setCreator(creator);
        task.setProject(project);
        task.setOrganization(org);
        task.setAssignees(new HashSet<>(assignees));
        em.persist(task);
        return task;
    }
}
