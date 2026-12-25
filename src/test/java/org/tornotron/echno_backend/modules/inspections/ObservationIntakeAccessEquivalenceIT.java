package org.tornotron.echno_backend.modules.inspections;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;

/**
 * Moving a person's machine observation intake onto the access matrix changes nobody's access
 * (design note 2.5). The old check admitted the {@code system-admin} and {@code observation-producer}
 * roles, the default of {@code echno.security.inspection.observation-intake-roles}, which no
 * environment overrides. A starting role holds {@code inspections:intake-observations} exactly when
 * its old role was one of those two; a role with no old counterpart, and the baseline, do not.
 */
class ObservationIntakeAccessEquivalenceIT extends RoleAssignmentITSupport {

    private static final Set<String> OLD_INTAKE_ROLES = Set.of("system-admin", "observation-producer");
    private static final AccessPermission INTAKE = AccessPermission.of("inspections:intake-observations");

    @Autowired
    private AccessService access;

    @BeforeEach
    void startingRoles() {
        reconciler.ensureStartingRoles(organization.getId());
        flush();
    }

    @ParameterizedTest
    @EnumSource(OrgRole.class)
    void aStartingRoleIntakesExactlyWhenItsOldRoleDid(OrgRole role) {
        Employee person = employee("intake-eq-" + role.getGroupName());
        assignments.assignOrgRoleAsSystem(person.getId(), role);
        flush();

        assertThat(access.check(subject(person), INTAKE)).as(role.getGroupName())
                .isEqualTo(OLD_INTAKE_ROLES.contains(role.getGroupName()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"management-director", "procurement-manager", "finance-manager", "client-owner",
            "detection-reviewer"})
    void aStartingRoleWithNoCounterpartDoesNotIntake(String slug) {
        Employee person = employee("intake-eq-" + slug);
        assignments.assignAsSystem(person.getId(), roleId(slug), null);
        flush();

        assertThat(access.check(subject(person), INTAKE)).as(slug).isFalse();
    }

    @Test
    void theBaselineAloneDoesNotIntake() {
        Employee person = employee("intake-eq-baseline");
        flush();

        assertThat(access.check(subject(person), INTAKE)).isFalse();
    }

    private AccessSubject subject(Employee person) {
        return new AccessSubject(organization.getId(), person.getId(), person.getUser().getId());
    }
}
