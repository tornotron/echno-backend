package org.tornotron.echno_backend.invitation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.invitation.dto.InvitationAssignableRoleDto;
import org.tornotron.echno_backend.invitation.dto.InvitationRoleDto;
import org.tornotron.echno_backend.modules.access.api.AccessRoleAssignments;
import org.tornotron.echno_backend.organization.Organization;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The roles an inviter is offered are exactly those an invitation from them is accepted with. */
class InvitationAssignableRolesIT extends InvitationITSupport {

    @Autowired
    private AccessRoleAssignments assignments;

    private List<InvitationAssignableRoleDto> offered() {
        PageQuery everything = new PageQuery();
        everything.setPageSize(500);
        return invitations.assignableRoles(everything).getContent();
    }

    @Test
    void theListIsPaged() {
        signedInAs(OrgRole.HR_ADMIN);
        PageQuery firstTwo = new PageQuery();
        firstTwo.setPageSize(2);
        PageQuery nextTwo = new PageQuery();
        nextTwo.setPageSize(2);
        nextTwo.setPageNo(1);

        var first = invitations.assignableRoles(firstTwo);
        var next = invitations.assignableRoles(nextTwo);

        assertThat(first.getTotalElements()).isEqualTo(offered().size());
        assertThat(first.getContent()).hasSize(2);
        assertThat(next.getContent()).hasSize(2).doesNotContainAnyElementsOf(first.getContent());
        assertThat(first.getContent()).containsExactlyElementsOf(offered().subList(0, 2));
    }

    @Test
    void anHrAdminIsOfferedWhatTheirRoleMayAssignAndNothingElse() {
        signedInAs(OrgRole.HR_ADMIN);

        List<InvitationAssignableRoleDto> offered = offered();

        assertThat(offered).extracting(InvitationAssignableRoleDto::slug)
                .contains("site-engineer", "procurement-manager", "hr-admin")
                .doesNotContain("system-admin", "employee");
        assertThat(offered).extracting(InvitationAssignableRoleDto::name).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER);
        assertThat(offered).filteredOn(role -> role.slug().equals("site-engineer"))
                .singleElement().extracting(InvitationAssignableRoleDto::organizationWideOnly).isEqualTo(true);
        assertThat(offered).filteredOn(role -> role.slug().equals("procurement-manager"))
                .singleElement().extracting(InvitationAssignableRoleDto::organizationWideOnly).isEqualTo(false);
    }

    @Test
    void theListAndTheInvitationCheckNeverDisagree() {
        signedInAs(OrgRole.HR_ADMIN);
        Set<UUID> offered = offered().stream()
                .map(InvitationAssignableRoleDto::id).collect(Collectors.toSet());

        List<UUID> everyOtherRole = jdbc.queryForList(
                "SELECT id FROM access_role WHERE organization_id = ? AND NOT is_baseline", UUID.class, organization.getId());
        for (UUID role : everyOtherRole) {
            if (offered.contains(role)) {
                assertThatCode(() -> assignments.checkAssignable(role, null)).doesNotThrowAnyException();
            } else {
                assertThatThrownBy(() -> assignments.checkAssignable(role, null)).isInstanceOf(AccessDeniedException.class);
            }
        }
        assertThat(offered).isNotEmpty();
        assertThat(everyOtherRole).hasSizeGreaterThan(offered.size());
    }

    @Test
    void anOfferedRoleIsAcceptedInAnInvitation() {
        signedInAs(OrgRole.HR_ADMIN);
        UUID siteEngineer = offered().stream()
                .filter(role -> role.slug().equals("site-engineer")).findFirst().orElseThrow().id();

        assertThat(invitations.invite(invitation("offered." + System.nanoTime() + "@example.test",
                new InvitationRoleDto(siteEngineer, null))).roles())
                .containsExactly(new InvitationRoleDto(siteEngineer, null));
    }

    @Test
    void aSystemAdminIsOfferedTheAdministratorRole() {
        signedInAs(OrgRole.SYSTEM_ADMIN);

        assertThat(offered()).extracting(InvitationAssignableRoleDto::slug).contains("system-admin");
    }

    @Test
    void aCallerWhoseRolesAssignNothingIsOfferedNothing() {
        signedInAs(OrgRole.SITE_ENGINEER);

        assertThat(offered()).isEmpty();
    }

    @Test
    void anotherOrganizationsRolesNeverAppear() {
        Organization other = anotherOrganization("Other");
        reconciler.reconcile(other.getId());
        Set<UUID> theirs = Set.copyOf(jdbc.queryForList(
                "SELECT id FROM access_role WHERE organization_id = ?", UUID.class, other.getId()));
        signedInAs(OrgRole.SYSTEM_ADMIN);

        List<InvitationAssignableRoleDto> offered = offered();

        assertThat(theirs).isNotEmpty();
        assertThat(offered).isNotEmpty().extracting(InvitationAssignableRoleDto::id).doesNotContainAnyElementsOf(theirs);
        assertThat(offered).extracting(InvitationAssignableRoleDto::id)
                .allMatch(id -> organization.getId().equals(jdbc.queryForObject(
                        "SELECT organization_id FROM access_role WHERE id = ?", Long.class, id)));
    }
}
