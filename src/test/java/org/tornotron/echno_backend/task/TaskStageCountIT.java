package org.tornotron.echno_backend.task;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.task.enums.TaskStatus;

/** The site progress report's Completed, In progress and Not started figures, on CockroachDB. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class TaskStageCountIT extends AbstractIntegrationTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private TaskRepository tasks;

    @Test
    void eachTaskIsCountedInExactlyOneStage() {
        AccessFixtures fixtures = new AccessFixtures(em);
        Organization mine = fixtures.organization("Stages " + System.nanoTime());
        Organization theirs = fixtures.organization("Stages other " + System.nanoTime());
        Project project = fixtures.project(mine, "Mine");
        Project theirProject = fixtures.project(theirs, "Theirs");
        Employee me = fixtures.employee(mine, "me-" + System.nanoTime());
        Employee them = fixtures.employee(theirs, "them-" + System.nanoTime());

        // Completed: by status, whatever the figure says, or by reaching 100.
        task(mine, project, me, TaskStatus.completed, 100.0);
        task(mine, project, me, TaskStatus.completed, 0.0);
        task(mine, project, me, TaskStatus.onGoing, 100.0);
        // In progress: being worked on, or some progress recorded.
        task(mine, project, me, TaskStatus.onGoing, 0.0);
        task(mine, project, me, TaskStatus.onGoing, null);
        task(mine, project, me, TaskStatus.upcoming, 40.0);
        task(mine, project, me, TaskStatus.onHold, 10.0);
        // Not started.
        task(mine, project, me, TaskStatus.upcoming, 0.0);
        task(mine, project, me, TaskStatus.upcoming, null);
        task(mine, project, me, TaskStatus.onHold, 0.0);
        task(theirs, theirProject, them, TaskStatus.completed, 100.0);
        em.flush();
        em.clear();
        em.unwrap(Session.class).enableFilter("orgFilter").setParameter("organizationId", mine.getId());

        Map<String, Long> counts = new TaskStageCounter(tasks).count(AccessFilter.all(mine.getId()));

        assertThat(counts).containsEntry("COMPLETED", 3L)
                .containsEntry("IN_PROGRESS", 4L)
                .containsEntry("NOT_STARTED", 3L);
    }

    @Test
    void aCallerLimitedToOneProjectCountsOnlyTheTasksTheReportListsForThem() {
        AccessFixtures fixtures = new AccessFixtures(em);
        Organization mine = fixtures.organization("Stages scoped " + System.nanoTime());
        Project visible = fixtures.project(mine, "Visible");
        Project hidden = fixtures.project(mine, "Hidden");
        Employee me = fixtures.employee(mine, "scoped-" + System.nanoTime());
        Employee other = fixtures.employee(mine, "scoped-other-" + System.nanoTime());

        task(mine, visible, other, TaskStatus.completed, 100.0);
        task(mine, visible, other, TaskStatus.onGoing, 20.0);
        task(mine, visible, other, TaskStatus.upcoming, null);
        task(mine, hidden, other, TaskStatus.completed, 100.0);
        task(mine, hidden, other, TaskStatus.onGoing, 50.0);
        task(mine, hidden, me, TaskStatus.upcoming, 0.0);
        em.flush();
        em.clear();
        em.unwrap(Session.class).enableFilter("orgFilter").setParameter("organizationId", mine.getId());
        TaskStageCounter counter = new TaskStageCounter(tasks);

        AccessFilter onTheProject = new AccessFilter(mine.getId(), false, Set.of(visible.getId()), null, null);
        assertThat(counter.count(onTheProject)).containsEntry("COMPLETED", 1L)
                .containsEntry("IN_PROGRESS", 1L)
                .containsEntry("NOT_STARTED", 1L);

        AccessFilter onTheProjectAndOwn = new AccessFilter(mine.getId(), false, Set.of(visible.getId()),
                new AccessFilter.Links(Set.of(me.getId()), null, null, null), null);
        assertThat(counter.count(onTheProjectAndOwn)).containsEntry("COMPLETED", 1L)
                .containsEntry("IN_PROGRESS", 1L)
                .containsEntry("NOT_STARTED", 2L);

        assertThat(counter.count(AccessFilter.none(mine.getId()))).containsEntry("COMPLETED", 0L)
                .containsEntry("IN_PROGRESS", 0L)
                .containsEntry("NOT_STARTED", 0L);
    }

    private void task(Organization org, Project project, Employee creator, TaskStatus status, Double progress) {
        Task task = new Task();
        task.setTitle(status + " " + progress);
        task.setStatus(status);
        task.setProgress(progress);
        task.setCreator(creator);
        task.setProject(project);
        task.setOrganization(org);
        task.setAssignees(new HashSet<>());
        em.persist(task);
    }
}
