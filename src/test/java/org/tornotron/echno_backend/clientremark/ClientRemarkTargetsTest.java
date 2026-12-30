package org.tornotron.echno_backend.clientremark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.service.InspectionRemarkTarget;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBill;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBillRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillRemarkTarget;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingAccess;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.task.TaskAccess;
import org.tornotron.echno_backend.task.TaskRemarkTarget;
import org.tornotron.echno_backend.task.TaskRepository;

/** Where each kind of item sends a client remark, and which caller may read or change it. */
class ClientRemarkTargetsTest {

    private static final Long ORG = 7L;
    private static final Long PROJECT = 70L;

    private final AccessRoleHolders roleHolders = mock(AccessRoleHolders.class);

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(ORG);
        when(roleHolders.onProject(ORG, PROJECT, AccessRoleHolders.PROJECT_MANAGER)).thenReturn(List.of(905L, 902L));
        when(roleHolders.onProject(ORG, PROJECT, "finance-manager")).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ---- Tasks: the assignee, else the project manager -----------------------------------

    @Test
    void aTaskGoesToItsAssigneeElseTheProjectManager() {
        TaskRepository tasks = mock(TaskRepository.class);
        TaskAccess taskAccess = mock(TaskAccess.class);
        when(taskAccess.allows(anyString(), any())).thenReturn(true);
        TaskRemarkTarget target = new TaskRemarkTarget(tasks, taskAccess, roleHolders);

        Task assigned = task(11L, Set.of(employee(44L), employee(41L)));
        Task unassigned = task(12L, Set.of());
        when(tasks.findByIdAndOrganization_Id(11L, ORG)).thenReturn(Optional.of(assigned));
        when(tasks.findByIdAndOrganization_Id(12L, ORG)).thenReturn(Optional.of(unassigned));

        RemarkedItem item = target.describe("11").orElseThrow();
        assertThat(item.responsibleId()).isEqualTo(41L);
        assertThat(item.projectId()).isEqualTo(PROJECT);
        assertThat(item.label()).isEqualTo("Task 11");
        assertThat(item.actionUrl()).isEqualTo("/users/dashboard/projects/all-projects/70/tasks/11");
        assertThat(target.describe("12").orElseThrow().responsibleId()).isEqualTo(902L);
        assertThat(target.describe("not-a-number")).isEmpty();
        assertThat(target.describe("99")).isEmpty();
    }

    // ---- Inspections: the inspector, else the project manager ----------------------------

    @Test
    void anInspectionGoesToItsInspectorElseTheProjectManagerAndReadsThroughTheInspectionGrants() {
        InspectionRepository inspections = mock(InspectionRepository.class);
        CallerAccess access = mock(CallerAccess.class);
        when(access.canOn(PROJECT, "inspections", "read")).thenReturn(true);
        when(access.canOn(PROJECT, "inspections", "edit")).thenReturn(false);
        InspectionRemarkTarget target = new InspectionRemarkTarget(inspections, access, roleHolders);

        Inspection withInspector = inspection(31L);
        Inspection withoutInspector = inspection(null);
        when(inspections.findByIdScoped(withInspector.getId())).thenReturn(Optional.of(withInspector));
        when(inspections.findByIdScoped(withoutInspector.getId())).thenReturn(Optional.of(withoutInspector));

        RemarkedItem item = target.describe(withInspector.getId().toString()).orElseThrow();
        assertThat(item.responsibleId()).isEqualTo(31L);
        assertThat(item.callerMayRead()).isTrue();
        assertThat(item.callerMayEdit()).isFalse();
        assertThat(item.label()).isEqualTo("INS-7 Slab check");
        assertThat(target.describe(withoutInspector.getId().toString()).orElseThrow().responsibleId())
                .isEqualTo(902L);
        assertThat(target.describe("12")).isEmpty();
    }

    // ---- Bills: the preparer, else the submitter, else finance, else the project manager ----

    @Test
    void aBillGoesToItsPreparerThenItsSubmitterThenTheFinanceManagerThenTheProjectManager() {
        ContractBillRepository bills = mock(ContractBillRepository.class);
        BillingAccess billingAccess = mock(BillingAccess.class);
        EmployeeRepository employees = mock(EmployeeRepository.class);
        BillRemarkTarget target = new BillRemarkTarget(bills, billingAccess, employees, roleHolders);
        when(employees.findByUserIdAndOrganizationId(500L, ORG)).thenReturn(Optional.of(employee(50L)));
        when(employees.findByUserIdAndOrganizationId(600L, ORG)).thenReturn(Optional.of(employee(60L)));

        ContractBill prepared = bill(500L, 600L);
        ContractBill submittedOnly = bill(null, 600L);
        ContractBill neither = bill(null, null);
        for (ContractBill bill : List.of(prepared, submittedOnly, neither)) {
            when(bills.findScoped(bill.getId(), ORG)).thenReturn(Optional.of(bill));
            when(billingAccess.onBill(bill.getId(), "read")).thenReturn(true);
            when(billingAccess.onBill(bill.getId(), "prepare")).thenReturn(true);
        }

        assertThat(target.describe(prepared.getId().toString()).orElseThrow().responsibleId()).isEqualTo(50L);
        assertThat(target.describe(submittedOnly.getId().toString()).orElseThrow().responsibleId()).isEqualTo(60L);
        assertThat(target.describe(neither.getId().toString()).orElseThrow().responsibleId()).isEqualTo(902L);

        when(roleHolders.onProject(ORG, PROJECT, "finance-manager")).thenReturn(List.of(808L));
        RemarkedItem toFinance = target.describe(neither.getId().toString()).orElseThrow();
        assertThat(toFinance.responsibleId()).isEqualTo(808L);
        assertThat(toFinance.actionUrl()).isEqualTo("/users/dashboard/inspections/billing/bills/" + neither.getId());
    }

    private static Employee employee(Long id) {
        Employee employee = new Employee();
        employee.setId(id);
        return employee;
    }

    private static Task task(Long id, Set<Employee> assignees) {
        Project project = new Project();
        project.setId(PROJECT);
        Task task = new Task();
        task.setId(id);
        task.setTitle("Task " + id);
        task.setProject(project);
        task.setAssignees(assignees);
        return task;
    }

    private static Inspection inspection(Long inspectorId) {
        Inspection inspection = new Inspection();
        inspection.setId(UUID.randomUUID());
        inspection.setInspectionNumber("INS-7");
        inspection.setTitle("Slab check");
        inspection.setProjectId(PROJECT);
        inspection.setInspectorId(inspectorId);
        return inspection;
    }

    private static ContractBill bill(Long preparedBy, Long submittedBy) {
        ContractBill bill = new ContractBill();
        bill.setId(UUID.randomUUID());
        bill.setProjectId(PROJECT);
        bill.setBillNumber("RA-1");
        bill.setPreparedBy(preparedBy);
        bill.setSubmittedBy(submittedBy);
        return bill;
    }
}
