package org.tornotron.echno_backend.modules.workprogress.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.modules.access.matrix.catalog.ScopeAwareAreas;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingArea;
import org.tornotron.echno_backend.project.Project;

/**
 * A billing permission held through a role given on one project counts on that project and on no
 * other, through the real engine and the starting roles' own grants, while a role given across the
 * organization still reaches every project. Before contractor bills registered as told apart by
 * project, the engine ignored every project-limited grant on the area, so a role given on one
 * project, the finance manager's payment authority included, did nothing on its bills.
 */
@Import(BillingArea.class)
class BillingProjectScopeIT extends RoleAssignmentITSupport {

    private static final String AREA = BillingArea.AREA;

    @Autowired
    private AccessService access;

    @Autowired
    private ScopeAwareAreas areas;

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
    void contractorBillsAreToldApartByProject() {
        assertThat(areas.isByProject(AREA)).isTrue();
    }

    @Test
    void aCustomRoleGivenOnOneProjectSignsThatProjectsBillsOnly() {
        // A role the organization made itself, under a name no screen knows. The starting Project Manager
        // has an old role counterpart, so it cannot be given on one project yet.
        UUID siteBilling = customRole("Site billing", "progress-bills:prepare", "progress-bills:verify",
                "progress-bills:certify", "progress-bills:approve", "progress-bills:edit");
        Employee manager = employee("billing-on-project");
        assignments.assignAsSystem(manager.getId(), siteBilling, theirs.getId());
        flush();
        AccessGuard guard = guardFor(manager);

        for (String action : new String[]{"prepare", "verify", "certify", "approve", "edit"}) {
            assertThat(guard.canOn(theirs.getId(), AREA, action)).as("%s on their project", action).isTrue();
            assertThat(guard.canOn(another.getId(), AREA, action)).as("%s on another project", action).isFalse();
            assertThat(guard.canOnAnyProject(AREA, action)).as(action).isTrue();
            assertThat(guard.projectsReached(AREA, action).projectIds()).as(action).containsExactly(theirs.getId());
            // The one plain guard left on the area (the document ingestion's BOQ writes) stays organization-wide.
            assertThat(guard.can(AREA, action)).as("%s through a plain guard", action).isFalse();
        }
        // Reading comes from the baseline, which every member of staff holds across the organization.
        assertThat(guard.projectsReached(AREA, "read").everything()).isTrue();
    }

    @Test
    void aFinanceManagerGivenTheRoleOnOneProjectAuthorizesThatProjectsPaymentsOnly() {
        Employee finance = employee("fm-on-project");
        assignments.assignAsSystem(finance.getId(), roleId("finance-manager"), theirs.getId());
        flush();
        AccessGuard guard = guardFor(finance);

        assertThat(guard.canOn(theirs.getId(), AREA, "authorize-payment")).isTrue();
        assertThat(guard.canOn(another.getId(), AREA, "authorize-payment")).isFalse();
        assertThat(guard.canOn(theirs.getId(), AREA, "approve")).as("the role holds no other billing step").isFalse();
    }

    @Test
    void aRoleGivenAcrossTheOrganizationStillReachesEveryProject() {
        Employee manager = employee("pm-org");
        assignments.assignOrgRoleAsSystem(manager.getId(), OrgRole.PROJECT_MANAGER);
        Employee finance = employee("fm-org");
        assignments.assignAsSystem(finance.getId(), roleId("finance-manager"), null);
        flush();
        AccessGuard managerGuard = guardFor(manager);
        AccessGuard financeGuard = guardFor(finance);

        for (String action : new String[]{"read", "prepare", "verify", "certify", "approve", "edit"}) {
            assertThat(managerGuard.can(AREA, action)).as(action).isTrue();
            assertThat(managerGuard.canOn(another.getId(), AREA, action)).as(action).isTrue();
            assertThat(managerGuard.projectsReached(AREA, action).everything()).as(action).isTrue();
        }
        assertThat(financeGuard.canOn(theirs.getId(), AREA, "authorize-payment")).isTrue();
        assertThat(financeGuard.canOn(another.getId(), AREA, "authorize-payment")).isTrue();
    }

    /** A role of this organization holding these permissions on all records. */
    private UUID customRole(String name, String... permissions) {
        UUID role = UUID.randomUUID();
        jdbc.update("INSERT INTO access_role (id, organization_id, slug, name, is_system, is_baseline, created_at, "
                + "updated_at) VALUES (?, ?, ?, ?, false, false, now(), now())",
                role, organization.getId(), "custom-" + role, name);
        for (String permission : permissions) {
            jdbc.update("INSERT INTO access_role_grant (id, role_id, permission_key, scope) VALUES (?, ?, ?, 'ALL')",
                    UUID.randomUUID(), role, permission);
        }
        return role;
    }

    private AccessGuard guardFor(Employee person) {
        CurrentAccessSubject current = mock(CurrentAccessSubject.class);
        when(current.resolve()).thenReturn(Optional.of(
                new AccessSubject(organization.getId(), person.getId(), person.getUser().getId())));
        return new AccessGuard(current, access, areas::isByProject);
    }
}
