package org.tornotron.echno_backend.invitation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.identity.ExternalInvitationId;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityTokenMapper;
import org.tornotron.echno_backend.common.identity.Principal;
import org.tornotron.echno_backend.common.identity.SignInMethod;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.dto.EmployeeJoinOrgDto;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationOutcome;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationPreviewDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationPreviewRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRequestDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationResultDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationResultRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRowStatus;
import org.tornotron.echno_backend.invitation.dto.InvitationDto;
import org.tornotron.echno_backend.invitation.dto.InvitationRoleDto;
import org.tornotron.echno_backend.organization.Organization;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Inviting an uploaded list: the preview's checks, and a confirm that goes the single invitation's way. */
class BulkInvitationIT extends InvitationITSupport {

    @Autowired
    private BulkInvitationService bulk;
    @Autowired
    private IdentityLinkService links;
    @Autowired
    private IdentityTokenMapper mapper;

    /** Addresses unique to the test: the fake provider is shared by every test in the context. */
    private final String tag = String.valueOf(System.nanoTime());

    private String address(String who) {
        return who + "." + tag + "@example.test";
    }

    private static MockMultipartFile csv(String text) {
        return new MockMultipartFile("file", "people.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8));
    }

    private static BulkInvitationRowDto row(int number, String name, String email, String designation, String phone) {
        return new BulkInvitationRowDto(number, name, email, designation, phone);
    }

    private static BulkInvitationRequestDto request(UUID role, BulkInvitationRowDto... rows) {
        return new BulkInvitationRequestDto(role, null, List.of(rows));
    }

    private int invitationsTo(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM invitation WHERE email = ?", Integer.class, email);
    }

    @Test
    void thePreviewSaysWhatIsWrongWithEachRowAndWritesNothing() {
        Employee admin = signedInAs(OrgRole.SYSTEM_ADMIN);
        admin.getUser().setEmail(address("admin"));
        Employee member = employee("member");
        em.flush();
        jdbc.update("UPDATE users_table SET email = ? WHERE id = ?", address("member"), member.getUser().getId());
        invitations.invite(invitation(address("invited")));
        int before = jdbc.queryForObject("SELECT count(*) FROM invitation", Integer.class);

        BulkInvitationPreviewDto preview = bulk.preview(csv("""
                Name,Email,Designation,Phone
                Ravi Kumar,%1$s,Site Engineer,+91 98470-12345
                ,%2$s,,
                Nobody,,,
                Bad Address,not-an-address,,
                Again,%3$s,,
                Short,%4$s,PM,
                Wrong Phone,%5$s,,call me
                Member,%6$s,,
                Invited,%7$s,,
                Me,%8$s,,
                """.formatted(address("ravi"), address("noname"), address("RAVI"), address("short"),
                address("phone"), address("member").toUpperCase(), address("invited"), address("admin"))));

        assertThat(preview.fileErrors()).isEmpty();
        assertThat(preview.maxRows()).isEqualTo(500);
        assertThat(preview.rows()).extracting(BulkInvitationPreviewRowDto::status).containsExactly(
                BulkInvitationRowStatus.READY, BulkInvitationRowStatus.INVALID, BulkInvitationRowStatus.INVALID,
                BulkInvitationRowStatus.INVALID, BulkInvitationRowStatus.INVALID, BulkInvitationRowStatus.INVALID,
                BulkInvitationRowStatus.INVALID, BulkInvitationRowStatus.ALREADY_MEMBER,
                BulkInvitationRowStatus.ALREADY_INVITED, BulkInvitationRowStatus.INVALID);
        assertThat(preview.rows().get(0).phone()).isEqualTo("+919847012345");
        assertThat(preview.rows().get(1).errors()).containsExactly("Name is empty.");
        assertThat(preview.rows().get(2).errors()).containsExactly("Email is empty.");
        assertThat(preview.rows().get(3).errors()).singleElement().asString().contains("is not an email address");
        assertThat(preview.rows().get(4).errors()).containsExactly("The same email as row 2.");
        assertThat(preview.rows().get(5).errors()).singleElement().asString().contains("Designation must be");
        assertThat(preview.rows().get(6).errors()).singleElement().asString().contains("is not a phone number");
        assertThat(preview.rows().get(9).errors()).containsExactly("This is your own address.");
        assertThat(preview.readyCount()).isEqualTo(1);
        assertThat(preview.invalidCount()).isEqualTo(7);
        assertThat(preview.skippedCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invitation", Integer.class)).isEqualTo(before);
    }

    @Test
    void aConfirmInvitesTheReadyRowsTheWayASingleInvitationDoes() {
        reconciler.reconcile(organization.getId());
        signedInAs(OrgRole.SYSTEM_ADMIN);
        UUID siteEngineer = role("site-engineer");

        BulkInvitationResultDto result = bulk.invite(request(siteEngineer,
                row(2, "Ravi Kumar", address("ravi"), "Site Engineer", "+91 98470 12345"),
                row(3, "", address("noname"), null, null),
                row(4, "Asha", address("asha"), null, null)));

        assertThat(result.rows()).extracting(BulkInvitationResultRowDto::outcome).containsExactly(
                BulkInvitationOutcome.SENT, BulkInvitationOutcome.FAILED, BulkInvitationOutcome.SENT);
        assertThat(result.sentCount()).isEqualTo(2);
        assertThat(result.failedCount()).isEqualTo(1);
        assertThat(result.rows().get(1).errors()).containsExactly("Name is empty.");
        assertThat(invitationsTo(address("noname"))).isZero();

        UUID ravi = result.rows().get(0).invitationId();
        InvitationDto recorded = invitations.get(ravi);
        assertThat(recorded.email()).isEqualTo(address("ravi"));
        assertThat(recorded.roles()).containsExactly(new InvitationRoleDto(siteEngineer, null));
        assertThat(recorded.employee().getEmployeeName()).isEqualTo("Ravi Kumar");
        assertThat(recorded.employee().getDesignation()).isEqualTo("Site Engineer");
        assertThat(recorded.employee().getPhone()).isEqualTo("+919847012345");
        assertThat(recorded.employee().getManagerId()).as("the sender reports for the list").isEqualTo(manager);
        assertThat(recorded.invitedByUserId()).isNotNull();
        assertThat(tasksFor(ravi)).containsExactly("SEND_INVITATION");
        assertThat(logActionsAbout(ravi)).containsExactly(InvitationService.CREATED);

        // The queued request reaches the identity provider exactly as a single invitation's does.
        delivery.send(ravi);
        assertThat(provider.invitationEmailsTo(address("ravi"))).isEqualTo(1);
        assertThat(providerIdOf(ravi)).isNotNull();
    }

    @Test
    void theEmployeeRoleIsTheDefaultAndGivesNoExtraRole() {
        signedInAs(OrgRole.SYSTEM_ADMIN);

        BulkInvitationResultDto result = bulk.invite(request(null, row(2, "Asha", address("asha"), null, null)));

        assertThat(result.rows().get(0).outcome()).isEqualTo(BulkInvitationOutcome.SENT);
        assertThat(invitations.get(result.rows().get(0).invitationId()).roles()).isEmpty();
    }

    @Test
    void aRepeatedConfirmSendsNothingTwice() {
        signedInAs(OrgRole.SYSTEM_ADMIN);
        BulkInvitationRequestDto request = request(null,
                row(2, "Ravi", address("ravi"), null, null), row(3, "Asha", address("asha"), null, null));

        BulkInvitationResultDto first = bulk.invite(request);
        BulkInvitationResultDto again = bulk.invite(request);

        assertThat(first.sentCount()).isEqualTo(2);
        assertThat(again.sentCount()).isZero();
        assertThat(again.skippedCount()).isEqualTo(2);
        assertThat(again.rows()).extracting(BulkInvitationResultRowDto::outcome)
                .containsOnly(BulkInvitationOutcome.ALREADY_INVITED);
        assertThat(invitationsTo(address("ravi"))).isEqualTo(1);
        assertThat(invitationsTo(address("asha"))).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM identity_task t JOIN invitation i ON i.id = t.invitation_id
                WHERE i.email IN (?, ?) AND t.kind = 'SEND_INVITATION'
                """, Integer.class, address("ravi"), address("asha"))).isEqualTo(2);
    }

    @Test
    void anAddressInvitedMeanwhileIsReportedNotSentAgain() {
        signedInAs(OrgRole.SYSTEM_ADMIN);
        invitations.invite(invitation(address("ravi")));

        BulkInvitationResultDto result = bulk.invite(request(null, row(2, "Ravi", address("ravi"), null, null)));

        assertThat(result.rows().get(0).outcome()).isEqualTo(BulkInvitationOutcome.ALREADY_INVITED);
        assertThat(invitationsTo(address("ravi"))).isEqualTo(1);
    }

    @Test
    void aRoleTheSenderMayNotGiveRefusesTheWholeList() {
        reconciler.reconcile(organization.getId());
        signedInAs(OrgRole.HR_ADMIN);

        assertThatThrownBy(() -> bulk.invite(request(role("system-admin"),
                row(2, "Ravi", address("ravi"), null, null))))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(invitationsTo(address("ravi"))).isZero();
    }

    @Test
    void anotherOrganizationsPeopleRoleAndInvitationsDoNotCount() {
        Organization other = anotherOrganization("Other");
        reconciler.reconcile(other.getId());
        UUID theirRole = role(other, "site-engineer");
        Employee theirs = fixtures.employee(other, "theirs-" + tag, EmployeeStatus.active);
        em.flush();
        jdbc.update("UPDATE users_table SET email = ? WHERE id = ?", address("theirs"), theirs.getUser().getId());
        Long here = organization.getId();
        signedInAs(OrgRole.SYSTEM_ADMIN);

        // Their open invitation, recorded straight into their organization.
        TenantContext.setCurrentOrgId(other.getId());
        invitations.create(other.getId(), address("both"), List.of(), new EmployeeJoinOrgDto(),
                null, Duration.ofDays(7));
        TenantContext.setCurrentOrgId(here);

        BulkInvitationPreviewDto preview = bulk.preview(csv("Name,Email\nTheirs,%s\nBoth,%s\n"
                .formatted(address("theirs"), address("both"))));
        assertThat(preview.rows()).extracting(BulkInvitationPreviewRowDto::status)
                .containsOnly(BulkInvitationRowStatus.READY);

        BulkInvitationResultDto result = bulk.invite(request(null,
                row(2, "Theirs", address("theirs"), null, null), row(3, "Both", address("both"), null, null)));
        assertThat(result.sentCount()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT organization_id FROM invitation WHERE email = ? ORDER BY organization_id",
                Long.class, address("both"))).containsExactlyInAnyOrder(here, other.getId());

        assertThatThrownBy(() -> bulk.invite(request(theirRole, row(2, "X", address("x"), null, null))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aSenderWhoIsNoEmployeeMustNameAManager() {
        Employee admin = signedInAs(OrgRole.SYSTEM_ADMIN);
        admin.setStatus(EmployeeStatus.inactive);
        employee("someone-active");

        assertThatThrownBy(() -> bulk.invite(request(null, row(2, "Ravi", address("ravi"), null, null))))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("managerId");
    }

    @Test
    void theListedNameAndPhoneFillTheNewEmployeeWhenTheAccountHasNone() {
        signedInAs(OrgRole.SYSTEM_ADMIN);
        String email = address("ravi");
        UUID id = bulk.invite(request(null, row(2, "Ravi Kumar", email, "Site Engineer", "+91 98470 12345")))
                .rows().get(0).invitationId();
        delivery.send(id);
        provider.addUser(email, true, "");
        ExternalUserId account = provider.acceptInvitation(new ExternalInvitationId(providerIdOf(id)), email);

        Long user = links.reconcile(new Principal(mapper.issuer(), account.value(), email, SignInMethod.UNKNOWN))
                .orElseThrow();

        em.flush();
        assertThat(jdbc.queryForObject("SELECT name FROM users_table WHERE id = ?", String.class, user))
                .isEqualTo("Ravi Kumar");
        assertThat(jdbc.queryForMap("SELECT employee_name, phone_number, designation FROM employee WHERE user_id = ?", user))
                .containsEntry("employee_name", "Ravi Kumar")
                .containsEntry("phone_number", "+919847012345")
                .containsEntry("designation", "Site Engineer");
    }
}
