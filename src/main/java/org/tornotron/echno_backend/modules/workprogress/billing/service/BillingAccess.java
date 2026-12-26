package org.tornotron.echno_backend.modules.workprogress.billing.service;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.ContractBillPaymentRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBillRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractBoqItemRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractDeductionRuleRepository;
import org.tornotron.echno_backend.modules.workprogress.billing.repository.ContractMilestoneRequirementRepository;
import org.tornotron.echno_backend.subcontract.SubContractRepository;

/**
 * Whether the caller may act on one contract, bill or record of a contract, by the project it sits on
 * ({@link BillingArea}). The guards ask this bean about the record their path names: a contract or a
 * bill answers for its own project, a BOQ item, deduction rule or milestone requirement for its
 * contract's, and a payment for its bill's.
 *
 * <p>A record that does not exist in this organization is let through, so the service answers 404
 * rather than a 403 that would say it exists. A contract on no project is reached only by a grant
 * across the organization.
 */
@Service("billingAccess")
public class BillingAccess {

    private final CallerAccess access;
    private final SubContractRepository subContracts;
    private final ContractBillRepository bills;
    private final ContractBoqItemRepository boqItems;
    private final ContractDeductionRuleRepository rules;
    private final ContractMilestoneRequirementRepository requirements;
    private final ContractBillPaymentRepository payments;

    public BillingAccess(CallerAccess access, SubContractRepository subContracts, ContractBillRepository bills,
                         ContractBoqItemRepository boqItems, ContractDeductionRuleRepository rules,
                         ContractMilestoneRequirementRepository requirements, ContractBillPaymentRepository payments) {
        this.access = access;
        this.subContracts = subContracts;
        this.bills = bills;
        this.boqItems = boqItems;
        this.rules = rules;
        this.requirements = requirements;
        this.payments = payments;
    }

    /**
     * The projects a list of bills or contracts narrows to for this action.
     *
     * @param project the project the list was asked for, or null for every project the caller reaches
     * @throws AccessDeniedException if the caller reaches no project, or not the one asked for
     */
    public ProjectReach listReach(String action, Long project) {
        ProjectReach reach = access.projectsReached(BillingArea.AREA, action);
        if (reach == null || reach.isEmpty() || (project != null && !reach.admits(project))) {
            throw new AccessDeniedException("Access denied: you cannot " + action + " contractor bills"
                    + (project == null ? "" : " on this project"));
        }
        return reach;
    }

    /** Whether the caller may do {@code action} on this contract's billing. */
    @Transactional(readOnly = true)
    public boolean onContract(Long subContractId, String action) {
        return subContractId == null || subContracts.findByIdAndOrganization_Id(subContractId, orgId())
                .map(contract -> onProject(contract.getProjectId(), action))
                .orElse(true);
    }

    /** Whether the caller may do {@code action} on this bill, its documents, notes, timeline and payments. */
    @Transactional(readOnly = true)
    public boolean onBill(UUID billId, String action) {
        return billId == null || bills.findScoped(billId, orgId())
                .map(bill -> onProject(bill.getProjectId(), action))
                .orElse(true);
    }

    /** Whether the caller may do {@code action} on this BOQ item: its contract's answer. */
    @Transactional(readOnly = true)
    public boolean onBoqItem(UUID itemId, String action) {
        return itemId == null || boqItems.findScoped(itemId, orgId())
                .map(item -> onContract(item.getSubContractId(), action))
                .orElse(true);
    }

    /** Whether the caller may do {@code action} on this deduction rule: its contract's answer. */
    @Transactional(readOnly = true)
    public boolean onRule(UUID ruleId, String action) {
        return ruleId == null || rules.findScoped(ruleId, orgId())
                .map(rule -> onContract(rule.getSubContractId(), action))
                .orElse(true);
    }

    /** Whether the caller may do {@code action} on this milestone requirement: its contract's answer. */
    @Transactional(readOnly = true)
    public boolean onRequirement(UUID requirementId, String action) {
        return requirementId == null || requirements.findScoped(requirementId, orgId())
                .map(requirement -> onContract(requirement.getSubContractId(), action))
                .orElse(true);
    }

    /** Whether the caller may do {@code action} on this payment: its bill's answer. */
    @Transactional(readOnly = true)
    public boolean onPayment(UUID paymentId, String action) {
        return paymentId == null || payments.findScoped(paymentId, orgId())
                .map(payment -> onBill(payment.getBillId(), action))
                .orElse(true);
    }

    private boolean onProject(Long projectId, String action) {
        return projectId == null
                ? access.can(BillingArea.AREA, action)
                : access.canOn(projectId, BillingArea.AREA, action);
    }

    private static Long orgId() {
        return TenantContext.getCurrentOrgId();
    }
}
