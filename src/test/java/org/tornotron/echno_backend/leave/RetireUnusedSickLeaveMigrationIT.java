package org.tornotron.echno_backend.leave;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.TransactionType;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.user.User;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Changeset 163 against a real CockroachDB. The statements are read out of the changelog file, so
 * the predicate tested is the migration's own: the Sick Leave earlier versions seeded is
 * deactivated where nobody used or configured it, and every other row is left as it was.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class RetireUnusedSickLeaveMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/163-simplify-default-leave-types.xml";
    private static final String CHANGESET = "163-retire-unused-default-sick-leave";

    @PersistenceContext
    private EntityManager entityManager;

    private Organization organization;
    private Employee employee;
    private String tag;

    private static List<String> statements() throws Exception {
        try (InputStream in = RetireUnusedSickLeaveMigrationIT.class.getClassLoader().getResourceAsStream(CHANGELOG)) {
            assertThat(in).as("changelog %s is on the classpath", CHANGELOG).isNotNull();
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList changeSets = document.getElementsByTagName("changeSet");
            for (int i = 0; i < changeSets.getLength(); i++) {
                Element changeSet = (Element) changeSets.item(i);
                if (!CHANGESET.equals(changeSet.getAttribute("id"))) {
                    continue;
                }
                List<String> statements = new ArrayList<>();
                NodeList children = changeSet.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child.getNodeType() == Node.ELEMENT_NODE && "sql".equals(child.getNodeName())) {
                        statements.add(child.getTextContent().trim().replaceAll(";\\s*$", ""));
                    }
                }
                assertThat(statements).isNotEmpty();
                return statements;
            }
        }
        throw new AssertionError("No changeset " + CHANGESET + " in " + CHANGELOG);
    }

    @BeforeEach
    void organizationAndEmployee() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        organization = new Organization();
        organization.setOrganizationName("Sick Co " + tag);
        organization.setOrganizationAddress("Chennai");
        organization.setOrganizationEmail("sick-" + tag + "@example.test");
        organization.setOrganizationPhone("0000000000");
        entityManager.persist(organization);

        User user = new User();
        user.setName("sick-" + tag);
        entityManager.persist(user);

        employee = new Employee();
        employee.setOrganization(organization);
        employee.setUser(user);
        employee.setEmployeeName("sick-" + tag);
        employee.setGender("U");
        employee.setPhoneNumber("0000000000");
        employee.setEmailAddress("sick-" + tag + "@emp.test");
        employee.setDateOfBirth(LocalDateTime.of(1990, 1, 1, 0, 0));
        employee.setJoiningDate(LocalDateTime.of(2024, 1, 10, 9, 0));
        entityManager.persist(employee);
    }

    /** Sick Leave exactly as LeavePolicyDefaultsSeeder wrote it before it was dropped from the defaults. */
    private LeavePolicy seededSick(Consumer<LeavePolicy> change) {
        LeavePolicy policy = new LeavePolicy();
        policy.setOrganization(organization);
        policy.setLeaveTypeCode("SL");
        policy.setLeaveTypeName("Sick Leave");
        policy.setDescription("Leave for illness or medical care.");
        policy.setAnnualQuota(12.0);
        policy.setDisplayOrder(1);
        policy.setIsActive(true);
        change.accept(policy);
        entityManager.persist(policy);
        return policy;
    }

    private LeavePolicy seededSick() {
        return seededSick(p -> { });
    }

    private LeaveBalance balance(LeavePolicy policy) {
        LeaveBalance balance = new LeaveBalance();
        balance.setOrganization(organization);
        balance.setEmployee(employee);
        balance.setLeavePolicy(policy);
        balance.setYear(2026);
        balance.setOpeningBalance(0.0);
        balance.setCarryForwardFromPrevious(0.0);
        balance.setAccrued(5.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCreatedAt(LocalDateTime.now());
        entityManager.persist(balance);
        return balance;
    }

    private void ledger(LeaveBalance balance, TransactionType type) {
        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(employee);
        transaction.setOrganization(organization);
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(type);
        transaction.setDays(1.0);
        transaction.setBalanceBefore(4.0);
        transaction.setBalanceAfter(5.0);
        transaction.setTransactionDate(LocalDate.of(2026, 5, 1));
        entityManager.persist(transaction);
    }

    private void request(LeavePolicy policy, LeaveStatus status) {
        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber("LR-" + tag + "-" + status);
        request.setEmployee(employee);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(LocalDate.of(2026, 3, 2));
        request.setEndDate(LocalDate.of(2026, 3, 2));
        request.setTotalDays(1.0);
        request.setReason("Fever");
        request.setStatus(status);
        request.setCreatedAt(LocalDateTime.now());
        request.setUpdatedAt(LocalDateTime.now());
        entityManager.persist(request);
    }

    private boolean isActive(LeavePolicy policy) {
        return (Boolean) entityManager.createNativeQuery(
                "SELECT is_active FROM leave_policy WHERE id = " + policy.getId()).getSingleResult();
    }

    private void run() throws Exception {
        entityManager.flush();
        for (String statement : statements()) {
            entityManager.createNativeQuery(statement).executeUpdate();
        }
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void anUnusedSeededSickLeaveIsDeactivated() throws Exception {
        LeavePolicy sick = seededSick();

        run();

        assertThat(isActive(sick)).isFalse();
        assertThat(((Number) entityManager.createNativeQuery(
                "SELECT count(*) FROM leave_policy WHERE id = " + sick.getId()).getSingleResult()).longValue())
                .as("deactivated, never deleted").isEqualTo(1L);
    }

    @Test
    void automaticAccrualAloneIsNotUse() throws Exception {
        LeavePolicy sick = seededSick();
        LeaveBalance balance = balance(sick);
        ledger(balance, TransactionType.ACCRUAL);
        ledger(balance, TransactionType.CARRY_FORWARD);
        ledger(balance, TransactionType.EXPIRY);

        run();

        assertThat(isActive(sick)).isFalse();
    }

    @Test
    void aSickLeaveWithAnyRequestStaysActive() throws Exception {
        LeavePolicy approved = seededSick();
        request(approved, LeaveStatus.APPROVED);

        run();

        assertThat(isActive(approved)).isTrue();
    }

    @Test
    void evenACancelledOrDraftRequestCountsAsUse() throws Exception {
        LeavePolicy sick = seededSick();
        request(sick, LeaveStatus.DRAFT);

        run();

        assertThat(isActive(sick)).isTrue();
    }

    @Test
    void aSickLeaveWithABalanceAdjustmentStaysActive() throws Exception {
        LeavePolicy sick = seededSick();
        LeaveBalance balance = balance(sick);
        ledger(balance, TransactionType.ACCRUAL);
        ledger(balance, TransactionType.ADJUSTMENT);

        run();

        assertThat(isActive(sick)).isTrue();
    }

    @Test
    void aSickLeaveWithAnOpeningBalanceStaysActive() throws Exception {
        LeavePolicy sick = seededSick();
        ledger(balance(sick), TransactionType.OPENING_BALANCE);

        run();

        assertThat(isActive(sick)).isTrue();
    }

    @Test
    void aSickLeaveAnAdministratorConfiguredIsLeftAlone() throws Exception {
        LeavePolicy quota = seededSick(p -> p.setAnnualQuota(10.0));

        run();

        assertThat(isActive(quota)).isTrue();
    }

    @Test
    void anyConfiguredFieldMarksItCustomised() throws Exception {
        List<Consumer<LeavePolicy>> changes = List.of(
                p -> p.setLeaveTypeName("Medical Leave"),
                p -> p.setDescription("Our own wording."),
                p -> p.setDescription(null),
                p -> p.setCarryForwardLimit(3.0),
                p -> p.setMaxDaysPerRequest(5.0),
                p -> p.setAdvanceNoticeDays(1),
                p -> p.setRequiresAttachment(true),
                p -> p.setAttachmentRequiredAfterDays(2),
                p -> p.setSupportingDocumentNote("Medical certificate"),
                p -> p.setApplicableGenders("FEMALE"),
                p -> p.setMinServiceMonths(3),
                p -> p.setAllowHalfDay(false),
                p -> p.setIsPaid(false),
                p -> p.setDisplayOrder(5),
                p -> p.setLeaveYearStartMonth(4));
        List<LeavePolicy> configured = new ArrayList<>();
        for (int i = 0; i < changes.size(); i++) {
            // One organization holds one SL, so each variant gets its own.
            if (i > 0) {
                organizationAndEmployee();
            }
            configured.add(seededSick(changes.get(i)));
        }

        run();

        assertThat(configured).allSatisfy(p -> assertThat(isActive(p)).as("SL %s", p.getId()).isTrue());
    }

    @Test
    void otherLeaveTypesAreNotTouched() throws Exception {
        List<LeavePolicy> defaults = LeavePolicyDefaultsSeeder.defaults();
        defaults.forEach(p -> {
            p.setOrganization(organization);
            entityManager.persist(p);
        });
        organizationAndEmployee();
        LeavePolicy ownSick = new LeavePolicy();
        ownSick.setOrganization(organization);
        ownSick.setLeaveTypeCode("SICK");
        ownSick.setLeaveTypeName("Sick Leave");
        ownSick.setDescription("Leave for illness or medical care.");
        ownSick.setAnnualQuota(12.0);
        ownSick.setDisplayOrder(1);
        entityManager.persist(ownSick);

        run();

        assertThat(defaults).allSatisfy(p -> assertThat(isActive(p)).as(p.getLeaveTypeCode()).isTrue());
        // Keyed on the code like the seeder; a type an organization declared under its own code
        // is its own configuration.
        assertThat(isActive(ownSick)).isTrue();
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        LeavePolicy unused = seededSick();
        organizationAndEmployee();
        LeavePolicy used = seededSick();
        request(used, LeaveStatus.APPROVED);
        run();

        run();

        assertThat(isActive(unused)).isFalse();
        assertThat(isActive(used)).isTrue();
    }
}
