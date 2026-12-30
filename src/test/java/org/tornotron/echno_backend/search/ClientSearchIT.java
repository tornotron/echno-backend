package org.tornotron.echno_backend.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.issue.Issue;
import org.tornotron.echno_backend.issue.enums.IssueStatus;
import org.tornotron.echno_backend.issue.enums.IssueType;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.modules.access.matrix.catalog.ScopeAwareAreas;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.task.enums.TaskStatus;

/**
 * Quick search through the real engine and the starting roles' own grants: a client or owner finds
 * the projects and tasks they are on and no issues; staff find every match in the organization.
 */
class ClientSearchIT extends RoleAssignmentITSupport {

    @Autowired
    private AccessService access;

    @Autowired
    private ScopeAwareAreas areas;

    @Autowired
    private SearchRepository repository;

    private Project theirs;
    private Project another;
    private String marker;

    @BeforeEach
    void twoProjectsWithATaskAndAnIssueEach() {
        reconciler.ensureStartingRoles(organization.getId());
        marker = "zq" + System.nanoTime();
        theirs = fixtures.project(organization, "Theirs " + marker);
        another = fixtures.project(organization, "Another " + marker);
        Employee creator = employee("creator");
        for (Project project : List.of(theirs, another)) {
            Task task = new Task();
            task.setTitle("Slab " + marker + " " + project.getProjectName());
            task.setStatus(TaskStatus.upcoming);
            task.setCreator(creator);
            task.setProject(project);
            task.setOrganization(organization);
            em.persist(task);
            Issue issue = new Issue();
            issue.setTitle("Crack " + marker + " " + project.getProjectName());
            issue.setDescription("Staff discussion");
            issue.setType(IssueType.safety);
            issue.setStatus(IssueStatus.open);
            issue.setOrganization(organization);
            issue.setCreatedBy(creator);
            issue.setTask(task);
            em.persist(issue);
        }
        flush();
    }

    @Test
    void aClientFindsOnlyTheirProjectAndItsTasksAndNoIssues() {
        Employee client = employee("client-search");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        theirs.getEmployees().add(client);
        em.merge(theirs);
        flush();

        List<SearchHit> hits = searchAs(client);

        assertThat(hits).isNotEmpty().allSatisfy(hit -> assertThat(hit.projectId()).isEqualTo(theirs.getId()));
        assertThat(hits).extracting(SearchHit::type)
                .containsExactly(SearchHitType.PROJECT, SearchHitType.TASK);
    }

    @Test
    void aClientOnNoProjectFindsNothing() {
        Employee client = employee("client-search-none");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        flush();

        assertThat(searchAs(client)).isEmpty();
    }

    @Test
    void staffFindEveryProjectTaskAndIssue() {
        Employee manager = employee("manager-search");
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        flush();

        List<SearchHit> hits = searchAs(manager);

        assertThat(hits).extracting(SearchHit::projectId).contains(theirs.getId(), another.getId());
        assertThat(hits).filteredOn(hit -> hit.type() == SearchHitType.ISSUE).hasSize(2);
    }

    private List<SearchHit> searchAs(Employee person) {
        CurrentAccessSubject current = mock(CurrentAccessSubject.class);
        when(current.resolve()).thenReturn(Optional.of(
                new AccessSubject(organization.getId(), person.getId(), person.getUser().getId())));
        AccessGuard guard = new AccessGuard(current, access, areas::isByProject);
        return new SearchService(repository, guard).search(marker, 25);
    }
}
