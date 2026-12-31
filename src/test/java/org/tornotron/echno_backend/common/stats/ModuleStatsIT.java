package org.tornotron.echno_backend.common.stats;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.indent.Indent;
import org.tornotron.echno_backend.indent.IndentAccess;
import org.tornotron.echno_backend.indent.IndentStatsService;
import org.tornotron.echno_backend.indent.dto.IndentStatsDto;
import org.tornotron.echno_backend.indent.enums.IndentStatus;
import org.tornotron.echno_backend.labour.Labour;
import org.tornotron.echno_backend.labour.LabourStatsService;
import org.tornotron.echno_backend.labour.dto.LabourStatsDto;
import org.tornotron.echno_backend.labour.enums.EmploymentType;
import org.tornotron.echno_backend.labour.enums.SkillLevel;
import org.tornotron.echno_backend.labour.enums.Status;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.matrix.AccessFixtures;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.payable.Payable;
import org.tornotron.echno_backend.payable.PayableAccess;
import org.tornotron.echno_backend.payable.PayableOutstanding;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrder;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderAccess;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderStatsService;
import org.tornotron.echno_backend.purchaseOrder.dto.PurchaseOrderStatsDto;
import org.tornotron.echno_backend.purchaseOrder.enums.PurchaseOrderStatus;
import org.tornotron.echno_backend.subcontract.SubContract;
import org.tornotron.echno_backend.subcontract.SubContractStatsService;
import org.tornotron.echno_backend.subcontract.dto.SubContractStatsDto;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.vendor.Vendor;
import org.tornotron.echno_backend.vendor.VendorStatsService;
import org.tornotron.echno_backend.vendor.dto.VendorStatsDto;
import org.tornotron.echno_backend.vendor.enums.VendorStatus;
import org.tornotron.echno_backend.vendor.enums.VendorType;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The module figures added for #1130 are counted in the database over exactly the records each
 * module's listing returns: never another organization's, only the projects a limited caller
 * reaches (a client given a read on their own projects, say), and zeros when they reach none.
 * Today in the sites' zone is fixed at 15 November 2026.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ModuleStatsIT extends AbstractIntegrationTest {

    private static final Clock TODAY = Clock.fixed(
            ZonedDateTime.of(2026, 11, 15, 12, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant(),
            ZoneId.of("Asia/Kolkata"));

    @Autowired
    private EntityManager em;

    private final IndentAccess indentAccess = mock(IndentAccess.class);
    private final PurchaseOrderAccess purchaseOrderAccess = mock(PurchaseOrderAccess.class);
    private final PayableAccess payableAccess = mock(PayableAccess.class);
    private final CurrentEmployeeService caller = mock(CurrentEmployeeService.class);

    private Organization mine;
    private Organization theirs;
    private Project first;
    private Project second;
    private Project theirProject;
    private Employee me;
    private Employee colleague;
    private Employee theirEmployee;
    private Vendor supplier;
    private Vendor other;
    private Vendor theirVendor;
    private int numbered;

    @BeforeEach
    void twoOrganizations() {
        AccessFixtures fixtures = new AccessFixtures(em);
        long run = System.nanoTime();
        mine = fixtures.organization("Stats " + run);
        theirs = fixtures.organization("Stats other " + run);
        first = fixtures.project(mine, "First");
        second = fixtures.project(mine, "Second");
        theirProject = fixtures.project(theirs, "Theirs");
        me = fixtures.employee(mine, "me-" + run);
        colleague = fixtures.employee(mine, "colleague-" + run);
        theirEmployee = fixtures.employee(theirs, "them-" + run);
        supplier = fixtures.vendor(mine, "Supplier " + run);
        other = fixtures.vendor(mine, "Other " + run);
        other.setStatus(VendorStatus.INACTIVE);
        other.setType(VendorType.SERVICES);
        theirVendor = fixtures.vendor(theirs, "Their supplier " + run);
        Employee caller = new Employee();
        caller.setId(me.getId());
        when(this.caller.currentEmployee()).thenReturn(Optional.of(caller));
    }

    @AfterEach
    void noTenant() {
        TenantContext.clear();
    }

    @Test
    void indentCountsCoverOnlyTheIndentsTheFilterAdmits() {
        indent(mine, first, me, IndentStatus.PENDING, LocalDate.of(2026, 11, 10));
        indent(mine, first, colleague, IndentStatus.ON_SITE, LocalDate.of(2026, 11, 1));
        indent(mine, second, colleague, IndentStatus.ORDERED, LocalDate.of(2026, 11, 20));
        indent(mine, second, colleague, IndentStatus.CANCELLED, LocalDate.of(2026, 10, 1));
        indent(theirs, theirProject, theirEmployee, IndentStatus.PENDING, LocalDate.of(2026, 11, 1));
        em.flush();
        IndentStatsService service = new IndentStatsService(em, indentAccess, caller, TODAY);

        when(indentAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(mine.getId()));
        IndentStatsDto all = service.stats(null, false);
        assertThat(all.total()).as("four of mine, never theirs").isEqualTo(4);
        assertThat(all.byStatus()).containsEntry("PENDING", 1L).containsEntry("ON_SITE", 1L)
                .containsEntry("ORDERED", 1L).containsEntry("CANCELLED", 1L).containsEntry("DELAYED", 0L);
        assertThat(all.open()).isEqualTo(2);
        assertThat(all.overdue()).as("pending and late; on site and cancelled are past their date but done")
                .isEqualTo(1);
        assertThat(service.stats(first.getId(), false).total()).isEqualTo(2);
        assertThat(service.stats(null, true).total()).as("the one I raised").isEqualTo(1);

        // A client given indents:read on the projects they are on reaches the first project only.
        when(indentAccess.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(mine.getId(), false, Set.of(first.getId()), null, null));
        IndentStatsDto reached = service.stats(null, false);
        assertThat(reached.total()).isEqualTo(2);
        assertThat(reached.open()).isEqualTo(1);
        assertThat(service.stats(second.getId(), false).total()).as("a project outside the reach").isZero();

        when(indentAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.none(mine.getId()));
        IndentStatsDto none = service.stats(null, false);
        assertThat(none.total()).isZero();
        assertThat(none.byStatus()).containsEntry("PENDING", 0L);
    }

    @Test
    void purchaseOrderFiguresCoverOnlyTheOrdersTheFilterAdmits() {
        order(mine, first, me, supplier, PurchaseOrderStatus.DRAFT, "100.00", null);
        order(mine, first, colleague, supplier, PurchaseOrderStatus.APPROVED, "200.00", LocalDate.of(2026, 11, 10));
        order(mine, second, colleague, other, PurchaseOrderStatus.SENT_TO_VENDOR, "300.00", LocalDate.of(2026, 11, 30));
        order(mine, second, colleague, supplier, PurchaseOrderStatus.CANCELLED, "1000.00", LocalDate.of(2026, 11, 1));
        order(theirs, theirProject, theirEmployee, theirVendor, PurchaseOrderStatus.APPROVED, "5000.00", null);
        em.flush();
        PurchaseOrderStatsService service = new PurchaseOrderStatsService(em, purchaseOrderAccess, caller, TODAY);

        when(purchaseOrderAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(mine.getId()));
        PurchaseOrderStatsDto all = service.stats(null, null, false);
        assertThat(all.total()).isEqualTo(4);
        assertThat(all.byStatus()).containsEntry("DRAFT", 1L).containsEntry("APPROVED", 1L)
                .containsEntry("SENT_TO_VENDOR", 1L).containsEntry("CANCELLED", 1L).containsEntry("REVERSED", 0L);
        assertThat(all.open()).isEqualTo(2);
        assertThat(all.overdueDeliveries()).isEqualTo(1);
        assertThat(all.orderedValue()).as("the cancelled order's value does not count").isEqualByComparingTo("600");
        assertThat(service.stats(null, other.getId(), false).orderedValue()).isEqualByComparingTo("300");
        assertThat(service.stats(first.getId(), null, false).total()).isEqualTo(2);
        assertThat(service.stats(null, null, true).total()).isEqualTo(1);
        assertThat(service.visibleOrderedValue()).isEqualByComparingTo("600");

        when(purchaseOrderAccess.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(mine.getId(), false, Set.of(first.getId()), null, null));
        PurchaseOrderStatsDto reached = service.stats(null, null, false);
        assertThat(reached.total()).isEqualTo(2);
        assertThat(reached.orderedValue()).isEqualByComparingTo("300");

        when(purchaseOrderAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.none(mine.getId()));
        assertThat(service.stats(null, null, false).total()).isZero();
        assertThat(service.stats(null, null, false).orderedValue()).isEqualByComparingTo("0");
        assertThat(service.visibleOrderedValue()).as("nothing to read is not nothing ordered").isNull();
    }

    @Test
    void labourCountsCoverOnlyTheRequestsOrganization() {
        labour(mine, first, Status.ACTIVE, EmploymentType.DAILY_WAGE);
        labour(mine, first, Status.ON_LEAVE, EmploymentType.MONTHLY);
        labour(mine, null, Status.TERMINATED, EmploymentType.CONTRACT);
        labour(theirs, theirProject, Status.ACTIVE, EmploymentType.DAILY_WAGE);
        em.flush();
        LabourStatsService service = new LabourStatsService(em);

        TenantContext.setCurrentOrgId(mine.getId());
        LabourStatsDto all = service.stats(null);
        assertThat(all.total()).isEqualTo(3);
        assertThat(all.active()).isEqualTo(1);
        assertThat(all.onLeave()).isEqualTo(1);
        assertThat(all.byStatus()).containsEntry("TERMINATED", 1L).containsEntry("INACTIVE", 0L);
        assertThat(all.byEmploymentType()).containsEntry("DAILY_WAGE", 1L).containsEntry("PIECE_RATE", 0L);
        assertThat(service.stats(first.getId()).total()).isEqualTo(2);

        TenantContext.setCurrentOrgId(theirs.getId());
        assertThat(service.stats(null).total()).isEqualTo(1);

        TenantContext.clear();
        assertThat(service.stats(null).total()).as("no organization, nothing counted").isZero();
    }

    @Test
    void subcontractFiguresCoverOnlyTheRequestsOrganization() {
        subcontract(mine, first, "active", "lumpsum", "1000", "200", "800");
        subcontract(mine, null, "draft", "itemRate", "500", null, "500");
        subcontract(mine, second, "terminated", "lumpsum", "300", "100", "0");
        subcontract(theirs, theirProject, "active", "lumpsum", "9999", "0", "9999");
        em.flush();
        SubContractStatsService service = new SubContractStatsService(em);

        TenantContext.setCurrentOrgId(mine.getId());
        SubContractStatsDto all = service.stats(null);
        assertThat(all.total()).isEqualTo(3);
        assertThat(all.active()).isEqualTo(1);
        assertThat(all.byStatus()).containsEntry("draft", 1L).containsEntry("terminated", 1L).containsEntry("onHold", 0L);
        assertThat(all.byType()).containsEntry("lumpsum", 2L).containsEntry("itemRate", 1L).containsEntry("costPlus", 0L);
        assertThat(all.committedValue()).as("drafts and terminated contracts are not committed")
                .isEqualByComparingTo("1000");
        assertThat(all.totalPaid()).isEqualByComparingTo("300");
        assertThat(all.totalDue()).isEqualByComparingTo("1300");
        assertThat(service.stats(first.getId()).total()).isEqualTo(1);

        TenantContext.clear();
        assertThat(service.stats(null).total()).isZero();
    }

    @Test
    void vendorFiguresCountTheOrganizationsVendorsAndOnlyTheMoneyTheCallerCanSee() {
        order(mine, first, me, supplier, PurchaseOrderStatus.APPROVED, "250.00", null);
        order(mine, second, me, other, PurchaseOrderStatus.APPROVED, "50.00", null);
        order(theirs, theirProject, theirEmployee, theirVendor, PurchaseOrderStatus.APPROVED, "5000.00", null);
        payable(mine, first, supplier, "100.00", "40.00");
        payable(mine, second, other, "100.00", "100.00");
        payable(theirs, theirProject, theirVendor, "100.00", "0.00");
        em.flush();
        VendorStatsService service = new VendorStatsService(em,
                new PurchaseOrderStatsService(em, purchaseOrderAccess, caller, TODAY),
                new PayableOutstanding(em, payableAccess));

        TenantContext.setCurrentOrgId(mine.getId());
        when(purchaseOrderAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(mine.getId()));
        when(payableAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.all(mine.getId()));
        VendorStatsDto all = service.stats();
        assertThat(all.total()).as("two of mine, never theirs").isEqualTo(2);
        assertThat(all.active()).isEqualTo(1);
        assertThat(all.byStatus()).containsEntry("INACTIVE", 1L).containsEntry("BLACKLISTED", 0L);
        assertThat(all.byType()).containsEntry("MATERIALS", 1L).containsEntry("SERVICES", 1L);
        assertThat(all.purchaseValue()).isEqualByComparingTo("300");
        assertThat(all.outstanding()).as("only the part still owed").isEqualByComparingTo("60");

        Set<Long> secondOnly = Set.of(second.getId());
        when(purchaseOrderAccess.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(mine.getId(), false, secondOnly, null, null));
        when(payableAccess.filter(AccessPermission.READ))
                .thenReturn(new AccessFilter(mine.getId(), false, secondOnly, null, null));
        VendorStatsDto reached = service.stats();
        assertThat(reached.total()).as("the vendor register is organization-wide").isEqualTo(2);
        assertThat(reached.purchaseValue()).isEqualByComparingTo("50");
        assertThat(reached.outstanding()).isEqualByComparingTo("0");

        when(purchaseOrderAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.none(mine.getId()));
        when(payableAccess.filter(AccessPermission.READ)).thenReturn(AccessFilter.none(mine.getId()));
        VendorStatsDto unread = service.stats();
        assertThat(unread.purchaseValue()).isNull();
        assertThat(unread.outstanding()).isNull();
    }

    private void indent(Organization org, Project project, Employee raisedBy, IndentStatus status, LocalDate expected) {
        Indent indent = new Indent();
        indent.setIndentNumber("IND-" + System.nanoTime() + "-" + ++numbered);
        indent.setCreatedAt(LocalDateTime.of(2026, 11, 1, 9, 0));
        indent.setCreatedBy(raisedBy);
        indent.setProject(project);
        indent.setOrganization(org);
        indent.setStatus(status);
        indent.setExpectedOn(expected.atTime(10, 0));
        em.persist(indent);
    }

    private void order(Organization org, Project project, Employee raisedBy, Vendor vendor, PurchaseOrderStatus status,
                       String amount, LocalDate expected) {
        PurchaseOrder order = new PurchaseOrder();
        order.setPoNumber("PO-" + System.nanoTime() + "-" + ++numbered);
        order.setVendor(vendor);
        order.setStatus(status);
        order.setCreatedBy(raisedBy);
        order.setProject(project);
        order.setOrganization(org);
        order.setTotalAmount(new BigDecimal(amount));
        order.setExpectedDeliveryDate(expected == null ? null : expected.atTime(10, 0));
        em.persist(order);
    }

    private void labour(Organization org, Project project, Status status, EmploymentType type) {
        int n = ++numbered;
        Labour labour = new Labour();
        labour.setLabourID("LAB-" + n);
        labour.setOrganization(org);
        labour.setFullName("Worker " + n);
        labour.setPhoneNumber("98765" + String.format("%05d", n));
        labour.setEmploymentType(type);
        labour.setSkillLevel(SkillLevel.SKILLED);
        labour.setStatus(status);
        labour.setJoiningDate(LocalDate.of(2026, 1, 1));
        labour.setCurrentProject(project);
        em.persist(labour);
    }

    private void subcontract(Organization org, Project project, String status, String type, String value, String paid,
                             String due) {
        SubContract contract = new SubContract();
        contract.setContractId("SC-" + System.nanoTime() + "-" + ++numbered);
        contract.setContractName("Contract " + numbered);
        contract.setContractorName("Contractor " + numbered);
        contract.setOrganization(org);
        contract.setProjectId(project == null ? null : project.getId());
        contract.setStatus(status);
        contract.setType(type);
        contract.setContractValue(new BigDecimal(value));
        contract.setTotalPaid(paid == null ? null : new BigDecimal(paid));
        contract.setTotalDue(new BigDecimal(due));
        em.persist(contract);
    }

    private void payable(Organization org, Project project, Vendor vendor, String recorded, String paid) {
        Payable payable = new Payable();
        payable.setOrganization(org);
        payable.setPayableNumber("PAY-" + System.nanoTime() + "-" + ++numbered);
        payable.setContractorName("Contractor " + numbered);
        payable.setAmountRecorded(new BigDecimal(recorded));
        payable.setAmountPaid(new BigDecimal(paid));
        payable.setProject(project);
        payable.setVendor(vendor);
        em.persist(payable);
    }
}
