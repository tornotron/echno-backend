package org.tornotron.echno_backend.clientremark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.clientremark.dto.ClientRemarkDto;
import org.tornotron.echno_backend.clientremark.dto.CreateClientRemarkRequest;
import org.tornotron.echno_backend.clientremark.repository.ClientRemarkRepository;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkOpenException;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkService;
import org.tornotron.echno_backend.clientremark.spi.ClientRemarkTarget;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.NotificationService;
import org.tornotron.echno_backend.leave.enums.NotificationType;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.guard.CurrentAccessSubject;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.modules.access.matrix.domain.AccessRole;
import org.tornotron.echno_backend.modules.access.matrix.repository.AccessFactsQueries;
import org.tornotron.echno_backend.modules.access.matrix.service.CachedAccessFactsSource;
import org.tornotron.echno_backend.modules.access.matrix.service.DatabaseAccessFactsSource;
import org.tornotron.echno_backend.modules.access.matrix.service.MatrixAccessService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.UserContextService;

/**
 * Client remarks against the real access matrix and database: who may leave one, who reads it, who may
 * resolve it, where it is routed, and the hold it puts on its item until it is resolved.
 *
 * <p>The item is a stand-in target so the rules under test are the remark's own; each real target's
 * routing is covered by {@code ClientRemarkTargetsTest}.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TenantEntityHelper.class, AccessFactsQueries.class, DatabaseAccessFactsSource.class,
        ClientRemarkGate.class})
class ClientRemarkServiceIT extends AbstractIntegrationTest {

    private static final String AREA = ClientRemarkArea.AREA;

    @PersistenceContext private EntityManager em;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private DatabaseAccessFactsSource database;
    @Autowired private ClientRemarkRepository remarkRepository;
    @Autowired private EmployeeRepository employeeRepository;
    @Autowired private TenantEntityHelper tenantEntityHelper;
    @Autowired private ClientRemarkGate gate;

    private final ConcurrentMapCacheManager cacheManager = new ConcurrentMapCacheManager();
    private final Map<String, RemarkedItem> items = new HashMap<>();
    private final Set<Long> editors = new HashSet<>();
    private UserContextService userContext;
    private NotificationService notifications;
    private ClientRemarkService service;
    private Employee acting;

    private String run;
    private Long orgId;
    private Long otherOrgId;
    private Long projectA;
    private Long projectB;
    private Employee client;
    private Employee inspector;
    private Employee bystander;
    private Employee editor;
    private Employee staffOfB;
    private Employee clientOfOtherOrg;

    @BeforeEach
    void seed() {
        TenantContext.clear();
        run = Long.toString(System.nanoTime());
        inTx(() -> {
            AccessFixtures fixtures = new AccessFixtures(em);
            Organization org = fixtures.organization("Remarks " + run);
            Organization other = fixtures.organization("Remarks other " + run);
            Project a = fixtures.project(org, "Tower A");
            Project b = fixtures.project(org, "Tower B");
            Project otherProject = fixtures.project(other, "Elsewhere");

            AccessRole clientRole = role(fixtures, org, "client", AccessScope.ASSIGNED_PROJECTS, "create");
            AccessRole staffRole = role(fixtures, org, "staff", AccessScope.ASSIGNED_PROJECTS, "read", "resolve");
            AccessRole otherClientRole = role(fixtures, other, "client", AccessScope.ASSIGNED_PROJECTS, "create");

            client = person(fixtures, org, "client", clientRole, a);
            inspector = person(fixtures, org, "inspector", staffRole, a);
            bystander = person(fixtures, org, "bystander", staffRole, a);
            editor = person(fixtures, org, "editor", staffRole, a);
            staffOfB = person(fixtures, org, "staff-b", staffRole, b);
            clientOfOtherOrg = person(fixtures, other, "client-other", otherClientRole, otherProject);
            em.flush();

            orgId = org.getId();
            otherOrgId = other.getId();
            projectA = a.getId();
            projectB = b.getId();
            return null;
        });

        items.put("insp-a", item("insp-a", projectA, inspector.getId()));
        items.put("insp-b", item("insp-b", projectB, staffOfB.getId()));
        items.put("insp-unrouted", item("insp-unrouted", projectA, null));
        editors.add(editor.getId());

        userContext = mock(UserContextService.class);
        CurrentEmployeeService currentEmployee = new CurrentEmployeeService(userContext, employeeRepository);
        MatrixAccessService accessService = new MatrixAccessService(
                new CachedAccessFactsSource(database, cacheManager), area -> area.equals(AREA));
        AccessGuard guard = new AccessGuard(new CurrentAccessSubject(currentEmployee), accessService,
                area -> area.equals(AREA));
        notifications = mock(NotificationService.class);
        service = new ClientRemarkService(remarkRepository, List.of(new StandInTarget()), guard, currentEmployee,
                tenantEntityHelper, employeeRepository, notifications);
        TenantContext.setCurrentOrgId(orgId);
    }

    @AfterEach
    void cleanup() {
        em.unwrap(Session.class).disableFilter("orgFilter");
        TenantContext.clear();
        if (orgId == null) {
            return;
        }
        for (Long org : List.of(orgId, otherOrgId)) {
            inTx(() -> {
                exec(org, "DELETE FROM client_remark WHERE organization_id = :org");
                exec(org, "DELETE FROM access_employee_role WHERE organization_id = :org");
                exec(org, "DELETE FROM access_role_grant WHERE role_id IN "
                        + "(SELECT id FROM access_role WHERE organization_id = :org)");
                exec(org, "DELETE FROM access_role WHERE organization_id = :org");
                exec(org, "DELETE FROM project_employees WHERE project_id IN "
                        + "(SELECT id FROM project WHERE organization_id = :org)");
                exec(org, "DELETE FROM project WHERE organization_id = :org");
                List<?> users = em.createNativeQuery("SELECT user_id FROM employee WHERE organization_id = :org")
                        .setParameter("org", org).getResultList();
                exec(org, "DELETE FROM employee WHERE organization_id = :org");
                if (!users.isEmpty()) {
                    List<Long> ids = users.stream().map(user -> Long.valueOf(user.toString())).toList();
                    em.createNativeQuery("DELETE FROM user_identity WHERE user_id IN (:ids)")
                            .setParameter("ids", ids).executeUpdate();
                    em.createNativeQuery("DELETE FROM users_table WHERE id IN (:ids)")
                            .setParameter("ids", ids).executeUpdate();
                }
                exec(org, "DELETE FROM organization WHERE id = :org");
                return null;
            });
        }
    }

    // ---------------------------------------------------------------------------------------
    // Leaving a remark
    // ---------------------------------------------------------------------------------------

    @Test
    void aClientLeavesARemarkThatGoesToThePersonResponsibleAndTellsThem() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "  The joint is cracked.  ")));

        assertThat(remark.status()).isEqualTo(ClientRemarkStatus.OPEN);
        assertThat(remark.body()).isEqualTo("The joint is cracked.");
        assertThat(remark.projectId()).isEqualTo(projectA);
        assertThat(remark.authorId()).isEqualTo(client.getId());
        assertThat(remark.routedToId()).isEqualTo(inspector.getId());
        assertThat(remark.itemLabel()).isEqualTo("Inspection insp-a");
        verify(notifications).deliver(argThat(to -> to.getId().equals(inspector.getId())),
                argThat(draft -> draft.type() == NotificationType.CLIENT_REMARK_RAISED
                        && draft.actionUrl().equals("/items/insp-a")));
    }

    @Test
    void aClientCannotResolveARemarkOrLeaveOneOnAProjectTheyAreNotOn() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Please recheck")));

        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(client, () -> service.resolve(remark.id(), "Fine")));
        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(client, () -> service.create(request("insp-b", "Not my project"))));
    }

    @Test
    void staffCannotLeaveARemark() {
        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(inspector, () -> service.create(request("insp-a", "From staff"))));
    }

    @Test
    void anItemTheCallerCannotReadIsReportedMissing() {
        items.put("hidden", new RemarkedItem(ClientRemarkItemType.INSPECTION, "hidden", projectA, "Hidden",
                inspector.getId(), false, false, "/items/hidden"));

        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> as(client, () -> service.create(request("hidden", "Can I see this?"))));
        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> as(client, () -> service.create(request("no-such-item", "?"))));
    }

    // ---------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------

    @Test
    void staffOnTheProjectAndTheAuthorReadTheRemarkAndNobodyElseDoes() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Read me")));

        assertThat(as(client, () -> service.get(remark.id())).id()).isEqualTo(remark.id());
        assertThat(as(bystander, () -> service.get(remark.id())).routedToMe()).isFalse();
        assertThat(as(inspector, () -> service.get(remark.id())).routedToMe()).isTrue();
        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> as(staffOfB, () -> service.get(remark.id())));
        assertThat(as(staffOfB, () -> service.listForItem(ClientRemarkItemType.INSPECTION, "insp-a", null, 0, 20))
                .getContent()).isEmpty();
    }

    @Test
    void anotherOrganizationNeverSeesOrResolvesTheRemark() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Ours only")));

        TenantContext.setCurrentOrgId(otherOrgId);
        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> as(clientOfOtherOrg, () -> service.get(remark.id())));
        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> as(clientOfOtherOrg, () -> service.resolve(remark.id(), "Not yours")));
        assertThat(as(clientOfOtherOrg,
                () -> service.listForProject(projectA, null, false, 0, 20)).getContent()).isEmpty();
    }

    @Test
    void theProjectListIsNewestFirstAndCanBeNarrowedToTheRemarksRoutedToMe() {
        ClientRemarkDto first = as(client, () -> service.create(request("insp-a", "First")));
        ClientRemarkDto second = as(client, () -> service.create(request("insp-unrouted", "Second")));
        ClientRemarkDto third = as(client, () -> service.create(request("insp-a", "Third")));

        assertThat(as(bystander, () -> service.listForProject(projectA, null, false, 0, 20)).getContent())
                .extracting(ClientRemarkDto::id).containsExactly(third.id(), second.id(), first.id());
        assertThat(as(inspector, () -> service.listForProject(projectA, ClientRemarkStatus.OPEN, true, 0, 20))
                .getContent()).extracting(ClientRemarkDto::id).containsExactly(third.id(), first.id());
        assertThat(as(inspector, () -> service.listForProject(projectA, ClientRemarkStatus.RESOLVED, false, 0, 20))
                .getContent()).isEmpty();
    }

    // ---------------------------------------------------------------------------------------
    // Resolving
    // ---------------------------------------------------------------------------------------

    @Test
    void thePersonItWentToResolvesItWithANoteAndTheAuthorIsTold() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Fix the joint")));

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(inspector, () -> service.resolve(remark.id(), "   ")));
        ClientRemarkDto resolved = as(inspector, () -> service.resolve(remark.id(), " Joint resealed. "));

        assertThat(resolved.status()).isEqualTo(ClientRemarkStatus.RESOLVED);
        assertThat(resolved.resolutionNote()).isEqualTo("Joint resealed.");
        assertThat(resolved.resolvedById()).isEqualTo(inspector.getId());
        assertThat(resolved.resolvedAt()).isNotNull();
        verify(notifications).deliver(argThat(to -> to.getId().equals(client.getId())),
                argThat(draft -> draft.type() == NotificationType.CLIENT_REMARK_RESOLVED));
        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> as(inspector, () -> service.resolve(remark.id(), "Again")))
                .withMessageContaining("already resolved");
    }

    @Test
    void someoneWhoMayChangeTheItemResolvesItButABystanderMayNot() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Who answers?")));

        assertThatExceptionOfType(AccessDeniedException.class)
                .isThrownBy(() -> as(bystander, () -> service.resolve(remark.id(), "Not mine")));
        assertThat(as(editor, () -> service.resolve(remark.id(), "Handled")).resolvedById())
                .isEqualTo(editor.getId());
    }

    @Test
    void anUnroutedRemarkIsLeftAndResolvedByWhoeverMayChangeTheItem() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-unrouted", "Anyone?")));

        assertThat(remark.routedToId()).isNull();
        verify(notifications, never()).deliver(any(), argThat(draft ->
                draft.type() == NotificationType.CLIENT_REMARK_RAISED));
        assertThat(as(editor, () -> service.resolve(remark.id(), "Seen to")).status())
                .isEqualTo(ClientRemarkStatus.RESOLVED);
    }

    // ---------------------------------------------------------------------------------------
    // The hold on the item
    // ---------------------------------------------------------------------------------------

    @Test
    void anOpenRemarkHoldsTheItemUntilItIsResolved() {
        ClientRemarkDto remark = as(client, () -> service.create(request("insp-a", "Stop and look")));

        assertThatExceptionOfType(ClientRemarkOpenException.class)
                .isThrownBy(() -> as(inspector, () -> {
                    gate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, "insp-a");
                    return null;
                }))
                .withMessageContaining(remark.id().toString())
                .withMessageContaining("Stop and look");
        // Another item, and the same id under another kind of item, are not held.
        assertThatCode(() -> as(inspector, () -> {
            gate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, "insp-b");
            gate.requireNoOpenRemark(ClientRemarkItemType.TASK, "insp-a");
            return null;
        })).doesNotThrowAnyException();

        as(inspector, () -> service.resolve(remark.id(), "Looked"));
        assertThatCode(() -> as(inspector, () -> {
            gate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, "insp-a");
            return null;
        })).doesNotThrowAnyException();
    }

    @Test
    void anOrganizationThatTurnsTheSettingOffIsNotHeld() {
        as(client, () -> service.create(request("insp-a", "Noted only")));
        inTx(() -> em.createNativeQuery("UPDATE organization SET client_remarks_block_changes = false WHERE id = :id")
                .setParameter("id", orgId).executeUpdate());

        assertThatCode(() -> as(inspector, () -> {
            gate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, "insp-a");
            return null;
        })).doesNotThrowAnyException();
    }

    @Test
    void anOrganizationHoldsItemsByDefault() {
        assertThat(inTx(() -> gate.blocksChanges(orgId))).isTrue();
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /** A stand-in item owner: reads are open, changes are for the named editors. */
    private class StandInTarget implements ClientRemarkTarget {

        @Override
        public ClientRemarkItemType type() {
            return ClientRemarkItemType.INSPECTION;
        }

        @Override
        public Optional<RemarkedItem> describe(String itemId) {
            return Optional.ofNullable(items.get(itemId)).map(found -> new RemarkedItem(found.type(), found.id(),
                    found.projectId(), found.label(), found.responsibleId(), found.callerMayRead(),
                    acting != null && editors.contains(acting.getId()), found.actionUrl()));
        }
    }

    private static RemarkedItem item(String id, Long projectId, Long responsible) {
        return new RemarkedItem(ClientRemarkItemType.INSPECTION, id, projectId, "Inspection " + id, responsible,
                true, false, "/items/" + id);
    }

    private static CreateClientRemarkRequest request(String itemId, String body) {
        return new CreateClientRemarkRequest(ClientRemarkItemType.INSPECTION, itemId, body);
    }

    private AccessRole role(AccessFixtures fixtures, Organization org, String slug, AccessScope scope,
                            String... actions) {
        AccessRole role = fixtures.newRole(org, slug + "-" + run);
        for (String action : actions) {
            role.grant(AccessPermission.of(AREA + ":" + action), scope);
        }
        em.persist(role);
        return role;
    }

    private Employee person(AccessFixtures fixtures, Organization org, String name, AccessRole role, Project on) {
        Employee person = fixtures.employee(org, "remark-" + name + "-" + run);
        fixtures.assign(org, person, role, null);
        on.getEmployees().add(person);
        return person;
    }

    /** Runs one step as this person, in its own committed transaction. */
    private <T> T as(Employee person, Supplier<T> work) {
        acting = person;
        when(userContext.getCurrentUserId()).thenReturn(person.getUser().getId());
        return inTx(work);
    }

    private void exec(Long org, String sql) {
        var query = em.createNativeQuery(sql);
        if (sql.contains(":org")) {
            query.setParameter("org", org);
        }
        query.executeUpdate();
    }

    private <T> T inTx(Supplier<T> work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tt.execute(status -> work.get());
    }
}
