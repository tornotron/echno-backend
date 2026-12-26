package org.tornotron.echno_backend.modules.access.matrix.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.identity.AdminSecondFactor;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityCapabilities;
import org.tornotron.echno_backend.common.identity.task.AdminSecondFactorOnGrant;
import org.tornotron.echno_backend.common.identity.task.IdentityTaskWorker;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.web.dto.AccessUserRoleRequest;

/**
 * A System Admin is asked for a second factor as soon as they are given the role, not at the next
 * restart: the grant queues the request and the identity task worker makes it. The grant stands whatever
 * the provider does, and a provider without the extra, such as WorkOS, is never asked.
 */
@Import({AdminSecondFactorOnGrant.class, IdentityTaskWorker.class})
class AdminSecondFactorOnGrantIT extends RoleAssignmentITSupport {

    @Autowired
    private IdentityTaskWorker worker;

    private final AdminSecondFactor secondFactor = mock(AdminSecondFactor.class);

    @BeforeEach
    void aProviderThatAsksForASecondFactor() {
        when(identityProvider.capabilities()).thenReturn(new IdentityCapabilities(Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.of(secondFactor)));
        reconciler.ensureStartingRoles(organization.getId());
    }

    private static ExternalUserId accountOf(Employee person) {
        return new ExternalUserId(person.getUser().getEmail());
    }

    private List<String> requestsFor(Employee person) {
        flush();
        return jdbc.queryForList("SELECT kind FROM identity_task WHERE account = ? AND status = 'PENDING'",
                String.class, accountOf(person).value());
    }

    private String statusOfTheRequestFor(Employee person) {
        return jdbc.queryForObject("SELECT status FROM identity_task WHERE account = ?", String.class,
                accountOf(person).value());
    }

    @Test
    void aSystemAdminGivenTheRoleOnTheRolesAndPermissionsScreenIsAskedAtOnce() {
        administrator("screen-granter");
        Employee granted = employee("screen-admin");

        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null)));

        assertThat(requestsFor(granted)).containsExactly("REQUIRE_SECOND_FACTOR");
        worker.runDue();
        verify(secondFactor).requireEnrolment(accountOf(granted));
        assertThat(statusOfTheRequestFor(granted)).isEqualTo("DONE");
    }

    @Test
    void aSystemAdminGivenTheRoleByAnAcceptedInvitationIsAskedAtOnce() {
        Employee invited = employee("invited-admin");

        // What accepting an invitation that holds the role does (IdentityLinkService.link).
        assignments.assignAsSystem(invited.getId(), roleId("system-admin"), null);

        assertThat(requestsFor(invited)).containsExactly("REQUIRE_SECOND_FACTOR");
        worker.runDue();
        verify(secondFactor).requireEnrolment(accountOf(invited));
    }

    @Test
    void aNewOrganizationsFirstAdministratorIsAskedAtOnce() {
        Employee creator = employee("first-admin");

        employeeService.assignOrgRoleAsSystem(creator.getId(), OrgRole.SYSTEM_ADMIN);

        assertThat(requestsFor(creator)).containsExactly("REQUIRE_SECOND_FACTOR");
    }

    @Test
    void anyOtherRoleAsksForNothing() {
        administrator("other-granter");
        Employee keeper = employee("store-keeper");

        writer.replaceUserRoles(keeper.getId(), List.of(new AccessUserRoleRequest(roleId("store-keeper"), null)));
        give(keeper.getId(), OrgRole.HR_ADMIN);

        assertThat(requestsFor(keeper)).isEmpty();
    }

    @Test
    void aRoleAlreadyHeldAsksForNothingMore() {
        administrator("repeat-granter");
        Employee granted = employee("repeat-admin");
        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null)));
        worker.runDue();

        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null),
                new AccessUserRoleRequest(roleId("store-keeper"), null)));

        assertThat(requestsFor(granted)).isEmpty();
    }

    @Test
    void theGrantStandsWhenTheProviderFailsAndTheRequestIsTriedAgain() {
        administrator("failing-granter");
        Employee granted = employee("failing-admin");
        doThrow(new IllegalStateException("keycloak down")).when(secondFactor).requireEnrolment(any());

        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null)));
        worker.runDue();

        assertThat(assignmentsOf(granted)).containsExactly("system-admin");
        assertThat(requestsFor(granted)).containsExactly("REQUIRE_SECOND_FACTOR");
        assertThat(jdbc.queryForObject("SELECT last_error FROM identity_task WHERE account = ?", String.class,
                accountOf(granted).value())).contains("keycloak down");
    }

    @Test
    void aProviderWithoutTheExtraIsNeverAsked() {
        // WorkOS offers no second factor of its own to ask for; it enforces its own sign-in policy.
        when(identityProvider.capabilities()).thenReturn(IdentityCapabilities.none());
        administrator("workos-granter");
        Employee granted = employee("workos-admin");

        writer.replaceUserRoles(granted.getId(), List.of(new AccessUserRoleRequest(roleId("system-admin"), null)));
        worker.runDue();

        assertThat(assignmentsOf(granted)).containsExactly("system-admin");
        assertThat(requestsFor(granted)).isEmpty();
        verifyNoInteractions(secondFactor);
    }
}
