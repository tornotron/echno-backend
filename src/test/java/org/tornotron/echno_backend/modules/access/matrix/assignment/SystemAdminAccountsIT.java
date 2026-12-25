package org.tornotron.echno_backend.modules.access.matrix.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.configuration.KeycloakAdminAccounts;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakTokenMapper;
import org.tornotron.echno_backend.common.startup.StartupTaskState;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.dto.EmployeeAccessRoleDto;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.employee.mapper.EmployeeMapper;
import org.tornotron.echno_backend.modules.access.matrix.domain.AccessRole;
import org.tornotron.echno_backend.modules.access.web.dto.AccessUserRoleRequest;
import org.tornotron.echno_backend.project.Project;

/**
 * Who the forced TOTP enrolment counts as a System Admin, read from the role assignments: whoever holds
 * the role, however they were given it, and nobody else. And the employee read, which names every role
 * a person holds where {@code orgRoles} names only the old ones.
 */
@Import({KeycloakAdminAccounts.class, KeycloakTokenMapper.class, StartupTaskState.class})
class SystemAdminAccountsIT extends RoleAssignmentITSupport {

    @Autowired
    private KeycloakAdminAccounts adminAccounts;

    @Autowired
    private EmployeeMapper mapper;

    @BeforeEach
    void theStartingRoles() {
        reconciler.ensureStartingRoles(organization.getId());
    }

    @Test
    void aSystemAdminGivenTheRoleOnTheRolesAndPermissionsScreenIsEnrolled() {
        administrator("screen-granter");
        Employee granted = employee("screen-admin");

        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null)));
        flush();

        assertThat(adminAccounts.systemAdminSubjects()).contains(subjectOf(granted));
    }

    @Test
    void aSystemAdminGivenTheRoleByAnAcceptedInvitationIsEnrolled() {
        Employee invited = employee("invited-admin");

        assignments.assignAsSystem(invited.getId(), roleId("system-admin"), null);
        flush();

        assertThat(adminAccounts.systemAdminSubjects()).contains(subjectOf(invited));
    }

    @Test
    void someoneWithoutTheRoleIsNotEnrolled() {
        Employee manager = employee("not-admin-pm");
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        Employee lookalike = employee("not-admin-lookalike");
        AccessRole made = fixtures.newRole(organization, "custom-system-admin");
        made.setName("System Admin (ours)");
        made.setCreatedBy(lookalike.getId());
        em.persist(made);
        fixtures.assign(organization, lookalike, made, null);
        Employee nobody = employee("not-admin-nobody");
        flush();

        assertThat(adminAccounts.systemAdminSubjects())
                .doesNotContain(subjectOf(manager), subjectOf(lookalike), subjectOf(nobody));
    }

    @Test
    void aSystemAdminWhoLosesTheRoleIsNoLongerEnrolled() {
        administrator("loser-granter");
        Employee demoted = employee("demoted-admin");
        UUID systemAdmin = roleId("system-admin");
        writer.replaceUserRoles(demoted.getId(), List.of(new AccessUserRoleRequest(systemAdmin, null)));
        flush();
        assertThat(adminAccounts.systemAdminSubjects()).contains(subjectOf(demoted));

        writer.replaceUserRoles(demoted.getId(), List.of());
        flush();

        assertThat(adminAccounts.systemAdminSubjects()).doesNotContain(subjectOf(demoted));
    }

    @Test
    void theEmployeeReadNamesEveryRoleHeldIncludingOnesTheOrganizationMade() {
        Employee person = employee("read-roles");
        assignments.assignOrgRoleAsSystem(person.getId(), OrgRole.PROJECT_MANAGER);
        AccessRole made = fixtures.newRole(organization, "site-lead");
        made.setName("Site Lead");
        made.setCreatedBy(person.getId());
        em.persist(made);
        Project site = fixtures.project(organization, "Harbour View " + System.nanoTime());
        fixtures.assign(organization, person, made, site.getId());
        flush();
        String projectManager = jdbc.queryForObject("SELECT name FROM access_role WHERE id = ?", String.class,
                roleId("project-manager"));

        EmployeeDto read = mapper.toDto(person);

        assertThat(read.getAccessRoles())
                .extracting(EmployeeAccessRoleDto::name, EmployeeAccessRoleDto::projectId,
                        EmployeeAccessRoleDto::projectName)
                .containsExactly(tuple(projectManager, null, null),
                        tuple("Site Lead", site.getId(), site.getProjectName()));
        assertThat(read.getOrgRoles()).containsExactly(OrgRole.PROJECT_MANAGER);
    }

    @Test
    void aRoleChangeInTheSameTransactionShowsInTheNextRead() {
        Employee person = employee("read-after-change");
        assertThat(mapper.toDto(person).getAccessRoles()).isEmpty();

        assignments.assignOrgRoleAsSystem(person.getId(), OrgRole.STORE_KEEPER);

        assertThat(mapper.toDto(person).getAccessRoles()).extracting(EmployeeAccessRoleDto::roleId)
                .containsExactly(roleId("store-keeper"));
    }

    private static String subjectOf(Employee person) {
        return person.getUser().getEmail();
    }
}
