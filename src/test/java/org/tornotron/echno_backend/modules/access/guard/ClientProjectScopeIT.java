package org.tornotron.echno_backend.modules.access.guard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.service.DocumentsAccess;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.modules.access.matrix.catalog.ScopeAwareAreas;
import org.tornotron.echno_backend.modules.inspections.service.InspectionAreas;
import org.tornotron.echno_backend.modules.inspections.service.InspectionReads;
import org.tornotron.echno_backend.modules.workprogress.service.ProgressAccess;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.task.TaskAccess;
import org.tornotron.echno_backend.wbs.WbsAccess;

/**
 * A client or owner reads the schedule, progress, inspections, non-conformance reports and shared
 * documents, the report and the tasks, of the projects they are a member of and of no other, through the real
 * engine and the starting role's own grants (access-031, access-034, access-035, access-036,
 * access-039), while staff keep reading every project.
 *
 * <p>The guard is the real {@code @access} bean over the real engine; only the caller is stood in,
 * since there is no request here. A plain guard on these areas is the one every write and every
 * unconverted handler keeps, so it is asserted to refuse the client too.
 */
@Import({WbsAccess.class, ProgressAccess.class, InspectionAreas.class, DocumentsAccess.class, TaskAccess.class})
class ClientProjectScopeIT extends RoleAssignmentITSupport {

    @Autowired
    private AccessService access;

    @Autowired
    private ScopeAwareAreas areas;

    /** Every area the client or owner reads by project. */
    private static final String[] AREAS = {WbsAccess.AREA, ProgressAccess.AREA, InspectionReads.INSPECTIONS,
            InspectionReads.NCRS, DocumentsAccess.AREA};

    private Project theirs;
    private Project another;

    @BeforeEach
    void twoProjects() {
        reconciler.ensureStartingRoles(organization.getId());
        theirs = fixtures.project(organization, "Theirs " + System.nanoTime());
        another = fixtures.project(organization, "Another " + System.nanoTime());
        flush();
    }

    @Test
    void everyAreaTheClientReadsIsToldApartByProject() {
        for (String area : AREAS) {
            assertThat(areas.isByProject(area)).as(area).isTrue();
        }
    }

    @Test
    void aClientGivenTheRoleAcrossTheOrganizationReadsOnlyTheProjectsTheyAreOn() {
        Employee client = employee("client-org");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        member(theirs, client);

        assertReadsOnlyTheirProject(guardFor(client));
    }

    @Test
    void aClientGivenTheRoleOnTheirProjectReadsOnlyThatProject() {
        Employee client = employee("client-project");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), theirs.getId());
        member(theirs, client);

        assertReadsOnlyTheirProject(guardFor(client));
    }

    @Test
    void aClientGivenTheRoleAcrossTheOrganizationAsksTheEchnoBotAndItsProvidersStillRefuse() {
        // The Echno Bot cell of the default roles (access-041). The assistant area does not tell
        // projects apart, so the grant is organization-wide; the bot's providers keep their own guards.
        Employee client = employee("client-bot");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        member(theirs, client);
        AccessGuard guard = guardFor(client);

        assertThat(guard.can("assistant", "ask")).isTrue();
        assertThat(guard.can("assistant", "admin")).isFalse();
        // Tasks are read on their own projects (access-044) and filtered there by the task service.
        assertThat(guard.can("tasks", "edit")).isFalse();
        assertThat(guard.can("team", "read")).isFalse();
    }

    @Test
    void aClientReadsTheTasksOfTheProjectsTheyAreOnAndChangesNone() {
        // access-044: the client or owner reads the tasks of its own projects, so it can leave a remark
        // on one, and no other project's. It is held either across the organization or on the project.
        Employee acrossTheOrganization = employee("client-tasks-org");
        assignments.assignAsSystem(acrossTheOrganization.getId(), roleId("client-owner"), null);
        member(theirs, acrossTheOrganization);
        Employee onTheirProject = employee("client-tasks-project");
        assignments.assignAsSystem(onTheirProject.getId(), roleId("client-owner"), theirs.getId());
        member(theirs, onTheirProject);
        AccessPermission read = AccessPermission.of("tasks:read");
        RecordFacts onTheirs = RecordFacts.of(organization.getId(), theirs.getId());
        RecordFacts onAnother = RecordFacts.of(organization.getId(), another.getId());

        for (Employee client : List.of(acrossTheOrganization, onTheirProject)) {
            AccessSubject subject = new AccessSubject(organization.getId(), client.getId(), client.getUser().getId());
            String who = client.getEmployeeName();
            assertThat(access.check(subject, read, onTheirs)).as("%s, a task on their project", who).isTrue();
            assertThat(access.check(subject, read, onAnother)).as("%s, a task on another project", who).isFalse();
            AccessFilter visible = access.filter(subject, read);
            assertThat(visible.everything()).as(who).isFalse();
            assertThat(visible.admits(onTheirs)).as(who).isTrue();
            assertThat(visible.admits(onAnother)).as(who).isFalse();
            for (String action : List.of("create", "edit", "delete")) {
                assertThat(access.check(subject, new AccessPermission("tasks", action), onTheirs))
                        .as("%s may not %s a task", who, action).isFalse();
            }
        }
    }

    @Test
    void aClientGivenTheRoleOnOneProjectDoesNotReachTheEchnoBot() {
        // A grant held through a project-limited assignment counts only on an area told apart by
        // project, which the assistant is not.
        Employee client = employee("client-bot-project");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), theirs.getId());
        member(theirs, client);

        assertThat(guardFor(client).can("assistant", "ask")).isFalse();
    }

    @Test
    void aClientOnNoProjectReadsNothing() {
        Employee client = employee("client-none");
        assignments.assignAsSystem(client.getId(), roleId("client-owner"), null);
        flush();
        AccessGuard guard = guardFor(client);

        for (String area : AREAS) {
            assertThat(guard.canOn(theirs.getId(), area, "read")).as(area).isFalse();
            assertThat(guard.canOnAnyProject(area, "read")).as(area).isFalse();
        }
        assertThat(guard.canOnAnyProject(DocumentsAccess.AREA, "read-reports")).isFalse();
    }

    @Test
    void aMemberOfStaffStillReadsEveryProjectAndWritesThroughThePlainGuard() {
        Employee manager = employee("manager");
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        flush();
        AccessGuard guard = guardFor(manager);

        for (String area : AREAS) {
            assertThat(guard.can(area, "read")).as(area).isTrue();
            assertThat(guard.canOn(another.getId(), area, "read")).as(area).isTrue();
            assertThat(guard.projectsReached(area, "read").everything()).as(area).isTrue();
        }
        assertThat(guard.can(WbsAccess.AREA, "edit")).isTrue();
        assertThat(guard.can(ProgressAccess.AREA, "create")).isTrue();
        assertThat(guard.can(DocumentsAccess.AREA, "edit")).isTrue();
        assertThat(guard.projectsReached(DocumentsAccess.AREA, "read-reports").everything()).isTrue();
    }

    private void assertReadsOnlyTheirProject(AccessGuard guard) {
        for (String area : AREAS) {
            assertThat(guard.canOn(theirs.getId(), area, "read")).as("%s on their project", area).isTrue();
            assertThat(guard.canOn(another.getId(), area, "read")).as("%s on another project", area).isFalse();
            assertThat(guard.projectsReached(area, "read").everything()).as(area).isFalse();
            assertThat(guard.projectsReached(area, "read").projectIds()).as(area).containsExactly(theirs.getId());
            assertThat(guard.canOnAnyProject(area, "read")).as(area).isTrue();
            // Every write and every handler not converted keeps the plain guard: organization-wide only.
            assertThat(guard.can(area, "read")).as("%s through a plain guard", area).isFalse();
        }
        assertThat(guard.can(WbsAccess.AREA, "edit")).isFalse();
        assertThat(guard.can(ProgressAccess.AREA, "create")).isFalse();
        // Sharing a file, and every other write on documents, stays staff only.
        assertThat(guard.can(DocumentsAccess.AREA, "edit")).isFalse();
        // The report covers their project only: the organization-wide report stays staff only.
        assertThat(guard.can(DocumentsAccess.AREA, "read-reports")).isFalse();
        assertThat(guard.canOnAnyProject(DocumentsAccess.AREA, "read-reports")).isTrue();
        assertThat(guard.canOn(theirs.getId(), DocumentsAccess.AREA, "read-reports")).isTrue();
        assertThat(guard.canOn(another.getId(), DocumentsAccess.AREA, "read-reports")).isFalse();
        assertThat(guard.projectsReached(DocumentsAccess.AREA, "read-reports").projectIds())
                .containsExactly(theirs.getId());
    }

    private void member(Project project, Employee person) {
        project.getEmployees().add(person);
        em.merge(project);
        flush();
    }

    private AccessGuard guardFor(Employee person) {
        CurrentAccessSubject current = mock(CurrentAccessSubject.class);
        when(current.resolve()).thenReturn(Optional.of(
                new AccessSubject(organization.getId(), person.getId(), person.getUser().getId())));
        return new AccessGuard(current, access, areas::isByProject);
    }
}
