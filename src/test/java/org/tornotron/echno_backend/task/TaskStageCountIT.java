package org.tornotron.echno_backend.task;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.util.HashSet;
import java.util.Map;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.employee.Employee;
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

        Map<String, Long> counts = new TaskStageCounter(tasks).count();

        assertThat(counts).containsEntry("COMPLETED", 3L)
                .containsEntry("IN_PROGRESS", 4L)
                .containsEntry("NOT_STARTED", 3L);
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
