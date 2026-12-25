package org.tornotron.echno_backend.user.emailchange;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.fake.FakeIdentityProvider;
import org.tornotron.echno_backend.common.identity.fake.FakeIdentityTokenMapper;
import org.tornotron.echno_backend.common.identity.link.UserIdentityLookup;
import org.tornotron.echno_backend.common.identity.task.IdentityTaskQueue;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.NotificationDraft;
import org.tornotron.echno_backend.leave.NotificationService;
import org.tornotron.echno_backend.leave.enums.NotificationType;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.modules.access.matrix.service.AccessChangeRecorder;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.emailchange.dto.EmailChangeRequestDto;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Sign-in email changes on CockroachDB, with the fake identity provider. AOP auto-configuration is imported
 * so the transactional service is proxied by class, as in the application; the test slice alone would give
 * it an interface proxy that cannot be injected as {@code EmailChangeService}.
 */
@DataJpaTest
@ImportAutoConfiguration(AopAutoConfiguration.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({EmailChangeService.class, IdentityTaskQueue.class, UserContextService.class, UserIdentityLookup.class,
        AccessChangeRecorder.class, EmailChangeServiceIT.Provider.class})
class EmailChangeServiceIT extends AbstractIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Provider {
        @Bean
        FakeIdentityProvider fakeIdentityProvider() {
            return new FakeIdentityProvider();
        }

        @Bean
        FakeIdentityTokenMapper fakeIdentityTokenMapper() {
            return new FakeIdentityTokenMapper();
        }
    }

    @Autowired
    private EntityManager em;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EmailChangeService emailChanges;
    @Autowired
    private FakeIdentityProvider provider;

    @MockitoBean
    private NotificationService notifications;
    @MockitoBean
    private AccessRoleHolders roleHolders;

    private Organization organization;
    private Employee person;
    private ExternalUserId personAccount;
    private Employee admin;
    /**
     * Unique per test: the fake provider is one bean for the cached context and keeps every address a
     * previous test applied, so a shared literal would read as taken by another account.
     */
    private String newAddress;

    @BeforeEach
    void anOrganizationWithAPersonAndAnAdmin() {
        AccessFixtures fixtures = new AccessFixtures(em, new FakeIdentityTokenMapper());
        organization = fixtures.organization("Email changes " + System.nanoTime());
        person = fixtures.employee(organization, "asha-" + System.nanoTime());
        admin = fixtures.employee(organization, "admin-" + System.nanoTime());
        em.flush();
        personAccount = linkedAtTheProvider(person, "asha." + System.nanoTime() + "@old.test");
        newAddress = "asha.new." + System.nanoTime() + "@example.test";
        linkedAtTheProvider(admin, "admin." + System.nanoTime() + "@example.test");
        when(roleHolders.acrossOrganization(eq(organization.getId()), anyCollection()))
                .thenReturn(List.of(admin.getId()));
        TenantContext.setCurrentOrgId(organization.getId());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    /** Gives the person an account at the fake provider with this address, and the same address in Echno. */
    private ExternalUserId linkedAtTheProvider(Employee employee, String email) {
        ExternalUserId account = provider.addUser(email, true, employee.getEmployeeName());
        jdbc.update("UPDATE user_identity SET subject = ? WHERE user_id = ?", account.value(), employee.getUser().getId());
        jdbc.update("UPDATE users_table SET email = ? WHERE id = ?", email, employee.getUser().getId());
        jdbc.update("UPDATE employee SET email_address = ? WHERE id = ?", email, employee.getId());
        em.clear();
        return account;
    }

    private void signedInAs(Employee employee) {
        String subject = jdbc.queryForObject("SELECT subject FROM user_identity WHERE user_id = ?", String.class,
                employee.getUser().getId());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                subject, null, AuthorityUtils.NO_AUTHORITIES));
    }

    private String emailOf(Employee employee) {
        return jdbc.queryForObject("SELECT email FROM users_table WHERE id = ?", String.class, employee.getUser().getId());
    }

    private List<String> logActionsAbout(UUID request) {
        em.flush();
        return jdbc.queryForList("""
                SELECT action FROM access_change_log
                WHERE organization_id = ? AND target_type = 'email-change-request' AND target_id = ?
                ORDER BY changed_at
                """, String.class, organization.getId(), request.toString());
    }

    @Test
    void aRequestWaitsForASystemAdminAndTellsThem() {
        signedInAs(person);

        EmailChangeRequestDto asked = emailChanges.request(newAddress.toUpperCase(java.util.Locale.ROOT));

        assertThat(asked.status()).isEqualTo(EmailChangeStatus.PENDING);
        assertThat(asked.newEmail()).isEqualTo(newAddress);
        assertThat(emailOf(person)).endsWith("@old.test");
        assertThat(provider.profile(personAccount)).get().satisfies(p -> assertThat(p.email()).endsWith("@old.test"));
        assertThat(logActionsAbout(asked.id())).containsExactly(EmailChangeService.REQUESTED);
        verify(notifications).deliverToAll(argThat((java.util.Collection<Employee> admins) -> admins.stream()
                        .anyMatch(e -> e.getId().equals(admin.getId()))),
                argThat((NotificationDraft draft) -> draft.type() == NotificationType.EMAIL_CHANGE_REQUESTED));
    }

    @Test
    void anApprovalChangesTheProviderThenEchnosRecord() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);

        EmailChangeRequestDto approved = emailChanges.approve(id);

        assertThat(approved.status()).isEqualTo(EmailChangeStatus.APPROVED);
        assertThat(approved.decidedByUserId()).isEqualTo(admin.getUser().getId());
        assertThat(jdbc.queryForList("SELECT kind FROM identity_task WHERE email_change_id = ? AND status = 'PENDING'",
                String.class, id)).containsExactly("CHANGE_EMAIL");
        verify(notifications).deliver(any(Employee.class),
                argThat((NotificationDraft draft) -> draft.type() == NotificationType.EMAIL_CHANGE_APPROVED));

        emailChanges.apply(id);

        assertThat(provider.profile(personAccount)).get().satisfies(p -> {
            assertThat(p.email()).isEqualTo(newAddress);
            assertThat(p.emailVerified()).isTrue();
        });
        assertThat(emailOf(person)).isEqualTo(newAddress);
        assertThat(jdbc.queryForObject("SELECT email_address FROM employee WHERE id = ?", String.class, person.getId()))
                .isEqualTo(newAddress);
        assertThat(emailChanges.mine()).isEmpty();
        signedInAs(person);
        assertThat(emailChanges.mine()).singleElement()
                .satisfies(r -> assertThat(r.status()).isEqualTo(EmailChangeStatus.APPLIED));
        assertThat(logActionsAbout(id)).containsExactly(
                EmailChangeService.REQUESTED, EmailChangeService.APPROVED, EmailChangeService.APPLIED);
    }

    @Test
    void applyingTwiceIsHarmless() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);
        emailChanges.approve(id);

        emailChanges.apply(id);
        emailChanges.apply(id);

        assertThat(logActionsAbout(id)).containsOnlyOnce(EmailChangeService.APPLIED);
    }

    @Test
    void aRejectionChangesNothingAndTellsThePersonWhy() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);

        EmailChangeRequestDto rejected = emailChanges.reject(id, "Use the company address");

        assertThat(rejected.status()).isEqualTo(EmailChangeStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo("Use the company address");
        assertThat(emailOf(person)).endsWith("@old.test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity_task WHERE email_change_id = ?", Integer.class, id))
                .isZero();
        verify(notifications).deliver(any(Employee.class), argThat((NotificationDraft draft) ->
                draft.type() == NotificationType.EMAIL_CHANGE_REJECTED && draft.message().contains("company address")));
        assertThatThrownBy(() -> emailChanges.approve(id)).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void anAddressTheProviderGaveAnotherAccountFailsTheRequest() {
        provider.addUser("taken.at.provider@example.test", true, "Someone Else");
        signedInAs(person);
        UUID id = emailChanges.request("taken.at.provider@example.test").id();
        signedInAs(admin);
        emailChanges.approve(id);

        emailChanges.apply(id);

        signedInAs(person);
        assertThat(emailChanges.mine()).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo(EmailChangeStatus.FAILED);
            assertThat(r.failureReason()).contains("already has another account");
        });
        assertThat(emailOf(person)).endsWith("@old.test");
        verify(notifications).deliver(any(Employee.class),
                argThat((NotificationDraft draft) -> draft.type() == NotificationType.EMAIL_CHANGE_FAILED
                        && draft.message().contains("You still sign in with")));
    }

    @Test
    void anAccountWithNoProviderLinkFailsTheRequestAndKeepsEchnosAddress() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);
        emailChanges.approve(id);
        jdbc.update("DELETE FROM user_identity WHERE user_id = ?", person.getUser().getId());

        emailChanges.apply(id);

        assertThat(emailChanges.list(EmailChangeStatus.FAILED, new PageQuery())).singleElement()
                .satisfies(r -> assertThat(r.failureReason()).contains("no sign-in provider link"));
        assertThat(emailOf(person)).endsWith("@old.test");
    }

    @Test
    void givingUpFailsAnApprovedRequestOnly() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);
        emailChanges.approve(id);

        emailChanges.giveUp(id, "IllegalStateException: provider down");

        assertThat(emailChanges.list(EmailChangeStatus.FAILED, new PageQuery())).singleElement()
                .satisfies(r -> assertThat(r.failureReason()).contains("provider down"));
        verify(notifications).deliver(any(Employee.class),
                argThat((NotificationDraft draft) -> draft.type() == NotificationType.EMAIL_CHANGE_FAILED
                        && !draft.message().contains("You still sign in with")));
    }

    @Test
    void theAddressMustBeNewAndFree() {
        signedInAs(person);

        assertThatThrownBy(() -> emailChanges.request(emailOf(person).toUpperCase()))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> emailChanges.request(emailOf(admin)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void oneOpenRequestAtATimeUntilItIsCancelled() {
        signedInAs(person);
        UUID first = emailChanges.request("asha.one@example.test").id();

        assertThatThrownBy(() -> emailChanges.request("asha.two@example.test"))
                .isInstanceOf(DuplicateResourceException.class);

        assertThat(emailChanges.cancel(first).status()).isEqualTo(EmailChangeStatus.CANCELLED);
        assertThat(emailChanges.request("asha.two@example.test").status()).isEqualTo(EmailChangeStatus.PENDING);
    }

    @Test
    void nobodyCancelsSomeoneElsesRequest() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        signedInAs(admin);

        assertThatThrownBy(() -> emailChanges.cancel(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void anotherOrganizationsAdminDoesNotSeeOrDecideTheRequest() {
        signedInAs(person);
        UUID id = emailChanges.request(newAddress).id();
        Organization other = new AccessFixtures(em, new FakeIdentityTokenMapper()).organization("Other " + System.nanoTime());
        em.flush();
        TenantContext.setCurrentOrgId(other.getId());
        signedInAs(admin);

        assertThat(emailChanges.list(null, new PageQuery())).isEmpty();
        assertThatThrownBy(() -> emailChanges.approve(id)).isInstanceOf(ResourceNotFoundException.class);
    }
}
