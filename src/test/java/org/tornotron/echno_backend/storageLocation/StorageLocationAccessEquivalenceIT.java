package org.tornotron.echno_backend.storageLocation;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.modules.access.guard.AccessGuardExpressions;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;
import org.tornotron.echno_backend.project.Project;

/**
 * Moving the storage locations, on the tenant API and its {@code /web} twin, onto the access matrix
 * changes nobody's access (design note 2.5): for every handler, a starting role reaches it exactly
 * when its old role did, and a role with no old counterpart, like the baseline alone, reaches no
 * handler, as before. The project manager and store keeper still read the locations, and only the
 * system admin defines, changes or removes one.
 *
 * <p>Roles are given the way the old screens give them, through the assignment writer, so its legacy
 * mirror writes the {@code employee_org_roles} row the old checks read in the same transaction. The old
 * answer is worked out from that row, and the new one from the engine on the seeded starting roles, both
 * for the area and for a location on a project. The area is not scope aware, so the two agree.
 */
class StorageLocationAccessEquivalenceIT extends RoleAssignmentITSupport {

    private static final Set<String> READERS = Set.of("system-admin", "project-manager", "store-keeper");
    private static final Set<String> ADMIN = Set.of("system-admin");

    /** Each handler's guard before the move, by controller and handler: one of these old roles. */
    private static final Map<String, Set<String>> OLD_GUARDS = Map.ofEntries(
            entry("StorageLocationController#createStorageLocation", ADMIN),
            entry("StorageLocationController#getStorageLocationById", READERS),
            entry("StorageLocationController#getAllStorageLocations", READERS),
            entry("StorageLocationController#getAllStorageLocationsPaginated", READERS),
            entry("StorageLocationController#getStorageLocationsByProject", READERS),
            entry("StorageLocationController#getStorageLocationsByType", READERS),
            entry("StorageLocationControllerWeb#createStorageLocation", ADMIN),
            entry("StorageLocationControllerWeb#getStorageLocationById", READERS),
            entry("StorageLocationControllerWeb#getAllStorageLocations", READERS),
            entry("StorageLocationControllerWeb#getAllStorageLocationsPaginated", READERS),
            entry("StorageLocationControllerWeb#getStorageLocationsByProject", READERS),
            entry("StorageLocationControllerWeb#getStorageLocationsByType", READERS),
            entry("StorageLocationControllerWeb#updateStorageLocation", ADMIN),
            entry("StorageLocationControllerWeb#deleteStorageLocation", ADMIN));

    @Autowired
    private AccessService access;

    private Project project;

    @BeforeEach
    void startingRoles() {
        reconciler.ensureStartingRoles(organization.getId());
        project = fixtures.project(organization, "Equivalence " + System.nanoTime());
        flush();
    }

    @Test
    void everyHandlerHasItsOldGuardRecorded() {
        assertThat(StorageLocationGuardsTest.handlers()).extracting(StorageLocationGuardsTest::key)
                .containsExactlyInAnyOrderElementsOf(OLD_GUARDS.keySet());
    }

    @ParameterizedTest
    @EnumSource(OrgRole.class)
    void aStartingRoleReachesExactlyWhatItsOldRoleDid(OrgRole role) {
        Employee person = employee("location-eq-" + role.getGroupName());
        assignments.assignOrgRoleAsSystem(person.getId(), role);

        Set<String> oldRoles = legacyRowsOf(person).stream()
                .map(name -> OrgRole.valueOf(name).getGroupName())
                .collect(Collectors.toSet());
        assertThat(oldRoles).containsExactly(role.getGroupName());
        assertReachesExactlyWhatTheOldGuardsGave(person, oldRoles);
    }

    // The starting roles left out here hold grants of their own in this area (access-031), or, for the
    // client or owner, no baseline.
    @ParameterizedTest
    @ValueSource(strings = {"finance-manager", "client-owner"})
    void aStartingRoleWithNoCounterpartReachesNoHandler(String slug) {
        Employee person = employee("location-eq-" + slug);
        assignments.assignAsSystem(person.getId(), roleId(slug), null);

        assertThat(legacyRowsOf(person)).isEmpty();
        assertReachesExactlyWhatTheOldGuardsGave(person, Set.of());
    }

    @Test
    void theBaselineAloneReachesNoHandler() {
        Employee person = employee("location-eq-baseline");

        assertThat(legacyRowsOf(person)).isEmpty();
        assertReachesExactlyWhatTheOldGuardsGave(person, Set.of());
    }

    private void assertReachesExactlyWhatTheOldGuardsGave(Employee person, Set<String> oldRoles) {
        flush();
        AccessSubject subject = new AccessSubject(organization.getId(), person.getId(), person.getUser().getId());
        // A location on a project, which is what a project store is.
        RecordFacts onAProject = RecordFacts.of(organization.getId(), project.getId());
        for (Method handler : StorageLocationGuardsTest.handlers()) {
            String key = StorageLocationGuardsTest.key(handler);
            boolean before = OLD_GUARDS.get(key).stream().anyMatch(oldRoles::contains);
            AccessPermission permission = permissionOf(handler);

            assertThat(access.check(subject, permission))
                    .as("%s for %s", key, oldRoles).isEqualTo(before);
            assertThat(access.check(subject, permission, onAProject))
                    .as("%s on a location for %s", key, oldRoles).isEqualTo(before);
        }
    }

    private static AccessPermission permissionOf(Method handler) {
        Set<AccessPermission> permissions = AccessGuardExpressions
                .parse(handler.getAnnotation(PreAuthorize.class).value()).permissions();
        assertThat(permissions).as(handler.getName()).hasSize(1);
        return permissions.iterator().next();
    }
}
