package org.tornotron.echno_backend.leave;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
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
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The four Casual Leave changesets of 163 against a real CockroachDB, read out of the changelog
 * file: an untouched December-cycle Casual Leave with nothing recorded moves to the calendar year,
 * an untouched calendar-year one with no carry limit stops carrying, untouched copies are renamed
 * Casual/Sick Leave, the current leave year's carry is taken out of an untouched one's balance, and
 * a configured one keeps what it has.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CasualLeaveDefaultsMigrationIT extends AbstractIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v4.0/163-simplify-default-leave-types.xml";

    @PersistenceContext
    private EntityManager entityManager;

    private Organization organization;
    private Employee employee;
    private String tag;

    private static List<String> statements(String id) throws Exception {
        try (InputStream in = CasualLeaveDefaultsMigrationIT.class.getClassLoader().getResourceAsStream(CHANGELOG)) {
            assertThat(in).as("changelog %s is on the classpath", CHANGELOG).isNotNull();
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            NodeList changeSets = document.getElementsByTagName("changeSet");
            for (int i = 0; i < changeSets.getLength(); i++) {
                Element changeSet = (Element) changeSets.item(i);
                if (!id.equals(changeSet.getAttribute("id"))) {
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
        throw new AssertionError("No changeset " + id + " in " + CHANGELOG);
    }

    @BeforeEach
    void organizationAndEmployee() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        organization = new Organization();
        organization.setOrganizationName("Casual Co " + tag);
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

    private static final String CALENDAR_YEAR = "163-casual-leave-calendar-year";
    private static final String NO_CARRY = "163-casual-leave-no-carry";
    private static final String RENAME = "163-casual-sick-leave-name";
    private static final String DROP_CARRY = "163-casual-leave-drop-current-carry";
    private static final String OLD = "Short-notice leave for personal matters.";
    private static final String NEW = "Short-notice leave for personal matters or illness.";

    /** Casual Leave as the seeder wrote it from 16 Dec 2026: December cycle, carry limit 0. */
    private LeavePolicy decemberCasual(Consumer<LeavePolicy> change) {
        LeavePolicy policy = casual();
        policy.setLeaveYearStartMonth(12);
        policy.setCarryForwardLimit(0.0);
        change.accept(policy);
        entityManager.persist(policy);
        return policy;
    }

    /** Casual Leave as the seeder wrote it before 16 Dec 2026: calendar year, no carry limit. */
    private LeavePolicy calendarCasual(Consumer<LeavePolicy> change) {
        LeavePolicy policy = casual();
        change.accept(policy);
        entityManager.persist(policy);
        return policy;
    }

    private LeavePolicy casual() {
        LeavePolicy policy = new LeavePolicy();
        policy.setOrganization(organization);
        policy.setLeaveTypeCode("CL");
        policy.setLeaveTypeName("Casual Leave");
        policy.setDescription(OLD);
        policy.setAnnualQuota(12.0);
        policy.setDisplayOrder(0);
        policy.setIsActive(true);
        return policy;
    }

    private void balance(LeavePolicy policy) {
        LeaveBalance balance = new LeaveBalance();
        balance.setOrganization(organization);
        balance.setEmployee(employee);
        balance.setLeavePolicy(policy);
        balance.setYear(2027);
        balance.setOpeningBalance(0.0);
        balance.setCarryForwardFromPrevious(0.0);
        balance.setAccrued(1.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCreatedAt(LocalDateTime.now());
        entityManager.persist(balance);
    }

    private void request(LeavePolicy policy) {
        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber("LR-" + tag);
        request.setEmployee(employee);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(LocalDate.of(2026, 12, 21));
        request.setEndDate(LocalDate.of(2026, 12, 21));
        request.setTotalDays(1.0);
        request.setReason("Personal");
        request.setStatus(LeaveStatus.APPROVED);
        request.setCreatedAt(LocalDateTime.now());
        request.setUpdatedAt(LocalDateTime.now());
        entityManager.persist(request);
    }

    private Object column(LeavePolicy policy, String column) {
        return entityManager.createNativeQuery(
                "SELECT " + column + " FROM leave_policy WHERE id = " + policy.getId()).getSingleResult();
    }

    private int startMonth(LeavePolicy policy) {
        return ((Number) column(policy, "leave_year_start_month")).intValue();
    }

    private Double carryLimit(LeavePolicy policy) {
        Object value = column(policy, "carry_forward_limit");
        return value == null ? null : ((Number) value).doubleValue();
    }

    private void run(String id) throws Exception {
        entityManager.flush();
        for (String statement : statements(id)) {
            entityManager.createNativeQuery(statement).executeUpdate();
        }
        entityManager.flush();
        entityManager.clear();
    }

    /** The four in changelog order. */
    private void runAll() throws Exception {
        run(CALENDAR_YEAR);
        run(NO_CARRY);
        run(RENAME);
        run(DROP_CARRY);
    }

    /** The leave year the changeset treats as current for a calendar-year policy. */
    private static int currentYear() {
        return LocalDate.now(ZoneId.of("Asia/Kolkata")).getYear();
    }

    private LeaveBalance carrying(LeavePolicy policy, int year, double carried) {
        LeaveBalance balance = new LeaveBalance();
        balance.setOrganization(organization);
        balance.setEmployee(employee);
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(carried);
        balance.setCarryForwardFromPrevious(carried);
        balance.setAccrued(3.0);
        balance.setUsed(1.0);
        balance.setPending(0.0);
        balance.setCreatedAt(LocalDateTime.now());
        entityManager.persist(balance);
        return balance;
    }

    private LeaveBalance reload(LeaveBalance balance) {
        return entityManager.find(LeaveBalance.class, balance.getId());
    }

    private List<Double> carryLedger(LeaveBalance balance) {
        return entityManager.createQuery("SELECT t.days FROM LeaveTransaction t WHERE t.leaveBalance.id = :b "
                        + "AND t.transactionType = :type", Double.class)
                .setParameter("b", balance.getId())
                .setParameter("type", org.tornotron.echno_backend.leave.enums.TransactionType.CARRY_FORWARD)
                .getResultList();
    }

    private void nextOrganization() {
        organizationAndEmployee();
    }

    @Test
    void anUntouchedDecemberCasualLeaveWithNothingRecordedMovesToTheCalendarYear() throws Exception {
        LeavePolicy casual = decemberCasual(p -> { });

        runAll();

        assertThat(startMonth(casual)).isEqualTo(1);
        assertThat(carryLimit(casual)).isZero();
        assertThat(column(casual, "leave_type_name")).isEqualTo("Casual/Sick Leave");
        assertThat(column(casual, "leave_type_code")).isEqualTo("CL");
        assertThat(column(casual, "description")).isEqualTo(NEW);
    }

    @Test
    void aDecemberCasualLeaveWithABalanceOrARequestKeepsItsCycle() throws Exception {
        LeavePolicy withBalance = decemberCasual(p -> { });
        balance(withBalance);
        nextOrganization();
        LeavePolicy withRequest = decemberCasual(p -> { });
        request(withRequest);

        runAll();

        assertThat(startMonth(withBalance)).isEqualTo(12);
        assertThat(startMonth(withRequest)).isEqualTo(12);
        // The name is only a label, so a used copy is still renamed.
        assertThat(column(withBalance, "leave_type_name")).isEqualTo("Casual/Sick Leave");
        assertThat(column(withRequest, "leave_type_name")).isEqualTo("Casual/Sick Leave");
    }

    @Test
    void anUntouchedCalendarYearCasualLeaveStopsCarryingEvenWhenUsed() throws Exception {
        LeavePolicy unused = calendarCasual(p -> { });
        nextOrganization();
        LeavePolicy used = calendarCasual(p -> { });
        request(used);
        balance(used);

        runAll();

        assertThat(carryLimit(unused)).isZero();
        assertThat(carryLimit(used)).isZero();
        assertThat(startMonth(used)).isEqualTo(1);
        assertThat(column(used, "leave_type_name")).isEqualTo("Casual/Sick Leave");
        assertThat(column(used, "description")).isEqualTo(NEW);
    }

    @Test
    void theCurrentYearsCarryIsTakenOutOfAnUntouchedCasualLeaveBalance() throws Exception {
        LeavePolicy casual = calendarCasual(p -> { });
        LeaveBalance current = carrying(casual, currentYear(), 5.0);
        LeaveBalance lastYear = carrying(casual, currentYear() - 1, 2.0);
        double availableBefore = current.getAvailableBalance();

        runAll();

        LeaveBalance after = reload(current);
        assertThat(after.getCarryForwardFromPrevious()).isZero();
        assertThat(after.getOpeningBalance()).isZero();
        assertThat(after.getAvailableBalance()).isEqualTo(availableBefore - 5.0);
        assertThat(carryLedger(current)).containsExactly(-5.0);
        // A closed year is history; only the current one is corrected.
        assertThat(reload(lastYear).getCarryForwardFromPrevious()).isEqualTo(2.0);

        runAll();

        assertThat(reload(current).getAvailableBalance()).isEqualTo(availableBefore - 5.0);
        assertThat(carryLedger(current)).containsExactly(-5.0);
    }

    @Test
    void aConfiguredCasualLeaveKeepsItsCarry() throws Exception {
        LeavePolicy ownQuota = calendarCasual(p -> p.setAnnualQuota(24.0));
        LeaveBalance balance = carrying(ownQuota, currentYear(), 5.0);

        runAll();

        assertThat(reload(balance).getCarryForwardFromPrevious()).isEqualTo(5.0);
        assertThat(carryLedger(balance)).isEmpty();
    }

    @Test
    void aConfiguredCasualLeaveIsLeftAlone() throws Exception {
        LeavePolicy ownLimit = calendarCasual(p -> p.setCarryForwardLimit(5.0));
        nextOrganization();
        LeavePolicy ownQuota = calendarCasual(p -> p.setAnnualQuota(24.0));
        nextOrganization();
        LeavePolicy ownWording = decemberCasual(p -> p.setDescription("Personal use"));
        nextOrganization();
        LeavePolicy ownOrder = decemberCasual(p -> p.setDisplayOrder(3));

        runAll();

        assertThat(carryLimit(ownLimit)).isEqualTo(5.0);
        assertThat(carryLimit(ownQuota)).isNull();
        assertThat(startMonth(ownWording)).isEqualTo(12);
        assertThat(startMonth(ownOrder)).isEqualTo(12);
        assertThat(List.of(ownLimit, ownQuota, ownWording, ownOrder))
                .allSatisfy(p -> assertThat(column(p, "leave_type_name")).isEqualTo("Casual Leave"));
    }

    @Test
    void aNameTheOrganizationChoseIsKept() throws Exception {
        LeavePolicy ownName = decemberCasual(p -> p.setLeaveTypeName("Personal Leave"));

        runAll();

        assertThat(column(ownName, "leave_type_name")).isEqualTo("Personal Leave");
        assertThat(column(ownName, "description")).isEqualTo(OLD);
    }

    @Test
    void otherTypesAreNotTouched() throws Exception {
        LeavePolicy earned = new LeavePolicy();
        earned.setOrganization(organization);
        earned.setLeaveTypeCode("EL");
        earned.setLeaveTypeName("Earned Leave");
        earned.setDescription("Planned leave earned with service.");
        earned.setAnnualQuota(15.0);
        earned.setDisplayOrder(2);
        entityManager.persist(earned);

        runAll();

        assertThat(carryLimit(earned)).as("Earned Leave keeps carrying").isNull();
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        LeavePolicy december = decemberCasual(p -> { });
        nextOrganization();
        LeavePolicy calendar = calendarCasual(p -> { });
        runAll();

        runAll();

        assertThat(startMonth(december)).isEqualTo(1);
        assertThat(carryLimit(december)).isZero();
        assertThat(carryLimit(calendar)).isZero();
    }
}
