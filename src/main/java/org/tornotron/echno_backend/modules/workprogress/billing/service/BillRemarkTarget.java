package org.tornotron.echno_backend.modules.workprogress.billing.service;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.spi.ClientRemarkTarget;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBill;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBillRepository;

/**
 * Running (RA) and milestone contractor bills as items a client may leave a remark on. A remark goes to
 * whoever prepared the bill, else whoever submitted it, else a finance manager on its project, else a
 * project manager there. The bill records its preparer and submitter as users, so each is looked up as
 * the employee they are in the organization. The caller reads a bill under {@code progress-bills:read}
 * and changes it under {@code progress-bills:prepare}, the action its edits are guarded by.
 */
@Component
public class BillRemarkTarget implements ClientRemarkTarget {

    /** The starting role a bill falls back to when nobody prepared or submitted it. */
    static final String FINANCE_MANAGER = "finance-manager";

    private final ContractBillRepository bills;
    private final BillingAccess billingAccess;
    private final EmployeeRepository employees;
    private final AccessRoleHolders roleHolders;

    public BillRemarkTarget(ContractBillRepository bills, BillingAccess billingAccess, EmployeeRepository employees,
                            AccessRoleHolders roleHolders) {
        this.bills = bills;
        this.billingAccess = billingAccess;
        this.employees = employees;
        this.roleHolders = roleHolders;
    }

    @Override
    public ClientRemarkItemType type() {
        return ClientRemarkItemType.BILL;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RemarkedItem> describe(String itemId) {
        UUID id = parse(itemId);
        Long organizationId = TenantContext.getCurrentOrgId();
        if (id == null || organizationId == null) {
            return Optional.empty();
        }
        return bills.findScoped(id, organizationId).map(bill -> new RemarkedItem(ClientRemarkItemType.BILL,
                bill.getId().toString(), bill.getProjectId(), bill.getBillNumber(),
                responsible(bill, organizationId),
                billingAccess.onBill(bill.getId(), "read"),
                billingAccess.onBill(bill.getId(), "prepare"),
                "/users/dashboard/inspections/billing/bills/" + bill.getId()));
    }

    private Long responsible(ContractBill bill, Long organizationId) {
        return employeeOf(bill.getPreparedBy(), organizationId)
                .or(() -> employeeOf(bill.getSubmittedBy(), organizationId))
                .or(() -> holder(organizationId, bill.getProjectId(), FINANCE_MANAGER))
                .or(() -> holder(organizationId, bill.getProjectId(), AccessRoleHolders.PROJECT_MANAGER))
                .orElse(null);
    }

    private Optional<Long> employeeOf(Long userId, Long organizationId) {
        return userId == null ? Optional.empty()
                : employees.findByUserIdAndOrganizationId(userId, organizationId).map(Employee::getId);
    }

    private Optional<Long> holder(Long organizationId, Long projectId, String role) {
        if (projectId == null) {
            return Optional.empty();
        }
        return roleHolders.onProject(organizationId, projectId, role).stream().min(Comparator.naturalOrder());
    }

    private static UUID parse(String itemId) {
        try {
            return itemId == null ? null : UUID.fromString(itemId.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
