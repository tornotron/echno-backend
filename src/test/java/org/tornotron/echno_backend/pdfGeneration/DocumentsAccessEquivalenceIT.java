package org.tornotron.echno_backend.pdfGeneration;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.guard.AccessGuardExpressions;
import org.tornotron.echno_backend.modules.access.matrix.assignment.RoleAssignmentITSupport;

/**
 * Moving the attachments and the organization report onto the access matrix changes nobody's
 * access (design note 2.5): every member still reads, files, renames and removes attachments,
 * through the baseline's documents actions, and a starting role reads the PDF report exactly when
 * its old role did: the system admin, the HR admin and the project manager, through
 * documents:read-reports.
 *
 * <p>Roles are given the way the old screens give them, through the assignment writer, so its legacy
 * mirror writes the {@code employee_org_roles} row the old checks read in the same transaction.
 * The check is on the permission alone; the client or owner's project scope is checked on its own.
 */
class DocumentsAccessEquivalenceIT extends RoleAssignmentITSupport {

    /** Any member of the organization, whatever role they hold. */
    private static final Set<String> MEMBERS = Set.of("any member");
    private static final Set<String> REPORT_READERS = Set.of("system-admin", "hr-admin", "project-manager");

    /** Each handler's guard before the move, by controller and handler. */
    private static final Map<String, Set<String>> OLD_GUARDS = Map.ofEntries(
            entry("AttachmentControllerWeb#creatAttachment", MEMBERS),
            entry("AttachmentControllerWeb#presignUploads", MEMBERS),
            entry("AttachmentControllerWeb#registerUploads", MEMBERS),
            entry("AttachmentControllerWeb#readAttachments", MEMBERS),
            entry("AttachmentControllerWeb#updateDocumentMetadata", MEMBERS),
            entry("AttachmentControllerWeb#updateSharing", MEMBERS),
            entry("AttachmentControllerWeb#deleteAttachment", MEMBERS),
            entry("ReportController#pdfReport", REPORT_READERS));

    @Autowired
    private AccessService access;

    @BeforeEach
    void startingRoles() {
        reconciler.ensureStartingRoles(organization.getId());
        flush();
    }

    @Test
    void everyHandlerHasItsOldGuardRecorded() {
        assertThat(DocumentsGuardsTest.handlers()).extracting(DocumentsGuardsTest::key)
                .containsExactlyInAnyOrderElementsOf(OLD_GUARDS.keySet());
    }

    @ParameterizedTest
    @EnumSource(OrgRole.class)
    void aStartingRoleReachesExactlyWhatItsOldRoleDid(OrgRole role) {
        Employee person = employee("documents-eq-" + role.getGroupName());
        assignments.assignOrgRoleAsSystem(person.getId(), role);

        Set<String> oldRoles = legacyRowsOf(person).stream()
                .map(name -> OrgRole.valueOf(name).getGroupName())
                .collect(Collectors.toSet());
        assertThat(oldRoles).containsExactly(role.getGroupName());
        assertReachesExactlyWhatTheOldGuardsGave(person, oldRoles);
    }

    // The client or owner holds no baseline. Since access-036 it reads the documents shared with it, and
    // since access-039 the report, on the projects it is a member of: those two only, and never across
    // the organization (#1105).
    @Test
    void theClientOrOwnerReadsSharedDocumentsAndTheReportOnTheirProjectsOnly() {
        Employee person = employee("documents-eq-client-owner");
        assignments.assignAsSystem(person.getId(), roleId("client-owner"), null);
        flush();
        AccessSubject subject = new AccessSubject(organization.getId(), person.getId(), person.getUser().getId());
        Set<AccessPermission> clientReads = Set.of(AccessPermission.of("documents:read"),
                AccessPermission.of("documents:read-reports"));

        assertThat(legacyRowsOf(person)).isEmpty();
        for (Method handler : DocumentsGuardsTest.handlers()) {
            AccessPermission permission = permissionOf(handler);
            assertThat(access.check(subject, permission)).as(DocumentsGuardsTest.key(handler))
                    .isEqualTo(clientReads.contains(permission));
            assertThat(access.grantsFor(subject).scopesFor(permission)).as(DocumentsGuardsTest.key(handler))
                    .doesNotContain(AccessScope.ALL);
        }
        for (AccessPermission permission : clientReads) {
            assertThat(access.grantsFor(subject).scopesFor(permission)).containsExactly(AccessScope.ASSIGNED_PROJECTS);
        }
    }

    @Test
    void theBaselineAloneReachesWhatAnyMemberDid() {
        Employee person = employee("documents-eq-baseline");

        assertThat(legacyRowsOf(person)).isEmpty();
        assertReachesExactlyWhatTheOldGuardsGave(person, Set.of());
    }

    private void assertReachesExactlyWhatTheOldGuardsGave(Employee person, Set<String> oldRoles) {
        flush();
        AccessSubject subject = new AccessSubject(organization.getId(), person.getId(), person.getUser().getId());
        for (Method handler : DocumentsGuardsTest.handlers()) {
            String key = DocumentsGuardsTest.key(handler);
            Set<String> guard = OLD_GUARDS.get(key);
            boolean before = guard == MEMBERS || guard.stream().anyMatch(oldRoles::contains);

            assertThat(access.check(subject, permissionOf(handler)))
                    .as("%s for %s", key, oldRoles).isEqualTo(before);
        }
    }

    private static AccessPermission permissionOf(Method handler) {
        Set<AccessPermission> permissions = AccessGuardExpressions
                .parse(handler.getAnnotation(PreAuthorize.class).value()).permissions();
        assertThat(permissions).as(handler.getName()).hasSize(1);
        return permissions.iterator().next();
    }
}
