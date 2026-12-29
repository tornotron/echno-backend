package org.tornotron.echno_backend.subcontract;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.subcontract.dto.ContractMilestoneDto;
import org.tornotron.echno_backend.subcontract.dto.SubContractCreationDto;
import org.tornotron.echno_backend.subcontract.dto.SubContractDto;
import org.tornotron.echno_backend.subcontract.mapper.SubContractMapper;
import org.tornotron.echno_backend.subcontract.enums.SubContractPaymentTerms;
import org.tornotron.echno_backend.subcontract.enums.SubContractStatus;
import org.tornotron.echno_backend.subcontract.enums.SubContractType;
import org.tornotron.echno_backend.wbs.WbsElement;
import org.tornotron.echno_backend.wbs.WbsElementRepository;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * CRUD + list for subcontracts. The subcontract is a header plus a list of
 * milestones; each milestone carries its own organization so tenant scoping
 * applies to the child rows directly.
 *
 * <p>An update keeps a milestone that the request names by id, so its id survives an edit of the
 * contract: bills and requirements recorded against it stay attached. A milestone left out of the
 * request is removed, unless a module still holds records against it ({@link SubContractRecords});
 * the same check guards deleting the whole contract, and moving it to another project: a module's
 * records keep the project they were made on, and its access checks ask about that project, so a
 * contract with records stays where they are.
 */
@Service
public class SubContractService {

    private final SubContractRepository subContractRepository;
    private final SubContractMapper subContractMapper;
    private final TenantEntityHelper tenantEntityHelper;
    private final ObjectProvider<SubContractRecords> contractRecords;
    private final WbsElementRepository wbsElements;

    public SubContractService(SubContractRepository subContractRepository,
                              SubContractMapper subContractMapper,
                              TenantEntityHelper tenantEntityHelper,
                              ObjectProvider<SubContractRecords> contractRecords,
                              WbsElementRepository wbsElements) {
        this.subContractRepository = subContractRepository;
        this.subContractMapper = subContractMapper;
        this.tenantEntityHelper = tenantEntityHelper;
        this.contractRecords = contractRecords;
        this.wbsElements = wbsElements;
    }

    @Transactional
    public SubContractDto create(SubContractCreationDto creationDto) {
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        SubContract subContract = new SubContract();
        subContract.setOrganization(organization);
        applyHeaderFields(subContract, creationDto);
        applyMilestones(subContract, creationDto.milestones(), organization);
        SubContract saved = subContractRepository.saveAndFlush(subContract);
        return subContractMapper.toDto(saved);
    }

    @Transactional(readOnly = true)
    public SubContractDto getById(Long id) {
        SubContract subContract = subContractRepository
                .findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Subcontract with ID " + id + " was not found in this organization"));
        return subContractMapper.toDto(subContract);
    }


    @Transactional(readOnly = true)
    public Page<SubContractDto> getPaginated(int pageNo, int pageSize, String search, String status, String type) {
        Pageable pageable = PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        return subContractRepository.search(searchPattern(search), blankToNull(status), blankToNull(type), pageable)
                .map(subContractMapper::toDto);
    }

    @Transactional
    public SubContractDto update(Long id, SubContractCreationDto creationDto) {
        SubContract subContract = subContractRepository
                .findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Subcontract with ID " + id + " was not found in this organization"));
        Organization organization = subContract.getOrganization();
        if (!Objects.equals(subContract.getProjectId(), creationDto.projectId())) {
            refuseIfRecordsHeld(id, "moved to another project");
        }

        applyHeaderFields(subContract, creationDto);

        // Merge the milestones by id: a named milestone is updated in place so its id, and what
        // is recorded against it, survives the edit; an unnamed one is added; a missing one is
        // removed (orphanRemoval) once no module holds records against it.
        mergeMilestones(subContract, creationDto.milestones(), organization);

        // saveAndFlush before mapping so the freshly inserted milestone ids are populated
        // on the returned DTO (without the flush the child ids are null).
        SubContract saved = subContractRepository.saveAndFlush(subContract);
        return subContractMapper.toDto(saved);
    }

    @Transactional
    public void delete(Long id) {
        SubContract subContract = subContractRepository
                .findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Subcontract with ID " + id + " was not found in this organization"));
        refuseIfRecordsHeld(id, "deleted");
        subContractRepository.delete(subContract);
    }

    private void refuseIfRecordsHeld(Long id, String change) {
        for (SubContractRecords records : contractRecords.orderedStream().toList()) {
            String held = records.recordsHeldAgainstContract(id);
            if (held != null) {
                throw new InvalidRequestException("Subcontract " + id + " has " + held
                        + " recorded against it, so it cannot be " + change);
            }
        }
    }

    /**
     * Copies the header scalars from the creation DTO. Project/supervisor/account-manager stay
     * plain ids. Type, status and payment terms are held to their vocabularies (#863): they were
     * stored as sent, so the form and the list badge drifted onto different sets of values.
     */
    private void applyHeaderFields(SubContract subContract, SubContractCreationDto dto) {
        subContract.setContractId(dto.contractId());
        subContract.setContractName(dto.contractName());
        subContract.setWorkDescription(dto.workDescription());
        subContract.setScopeOfWork(dto.scopeOfWork());

        subContract.setContractorName(dto.contractorName());
        subContract.setContractorContactPerson(dto.contractorContactPerson());
        subContract.setContractorPhone(dto.contractorPhone());
        subContract.setContractorEmail(dto.contractorEmail());
        subContract.setContractorAddress(dto.contractorAddress());
        subContract.setContractorGst(dto.contractorGst());
        subContract.setContractorPan(dto.contractorPan());
        subContract.setContractorLicense(dto.contractorLicense());

        subContract.setType(SubContractType.requireValid("type", dto.type()));
        subContract.setStatus(SubContractStatus.requireValid("status", dto.status()));

        subContract.setContractValue(dto.contractValue());
        if (dto.currency() != null) {
            subContract.setCurrency(dto.currency());
        }
        subContract.setMobilizationAdvance(dto.mobilizationAdvance());
        subContract.setRetentionPercentage(dto.retentionPercentage());
        subContract.setTotalPaid(dto.totalPaid());
        subContract.setTotalDue(dto.totalDue());
        subContract.setPaymentTerms(SubContractPaymentTerms.requireValid("paymentTerms", dto.paymentTerms()));

        subContract.setStartDate(dto.startDate());
        subContract.setEndDate(dto.endDate());
        subContract.setActualCompletionDate(dto.actualCompletionDate());
        subContract.setCompletionPercentage(dto.completionPercentage());

        subContract.setProjectId(dto.projectId());
        subContract.setProjectName(dto.projectName());

        subContract.setQualityRating(dto.qualityRating());
        subContract.setTimelinessRating(dto.timelinessRating());
        subContract.setSafetyRating(dto.safetyRating());
        subContract.setOverallRating(dto.overallRating());

        subContract.setInsuranceProvider(dto.insuranceProvider());
        subContract.setInsurancePolicyNumber(dto.insurancePolicyNumber());
        subContract.setInsuranceExpiry(dto.insuranceExpiry());

        subContract.setBankName(dto.bankName());
        subContract.setBankAccountNumber(dto.bankAccountNumber());
        subContract.setBankIfsc(dto.bankIfsc());

        subContract.setSupervisorId(dto.supervisorId());
        subContract.setAccountManagerId(dto.accountManagerId());

        subContract.setPenaltyClause(dto.penaltyClause());
        subContract.setWarrantyPeriod(dto.warrantyPeriod());
        subContract.setNotes(dto.notes());
    }

    private void mergeMilestones(SubContract subContract,
                                 List<ContractMilestoneDto> milestoneDtos,
                                 Organization organization) {
        List<ContractMilestoneDto> incoming = milestoneDtos == null ? List.of() : milestoneDtos;
        Map<Long, ContractMilestone> existing = new HashMap<>();
        for (ContractMilestone milestone : subContract.getMilestones()) {
            existing.put(milestone.getId(), milestone);
        }
        Set<Long> kept = new HashSet<>();
        for (ContractMilestoneDto dto : incoming) {
            if (dto.id() == null) {
                continue;
            }
            if (!existing.containsKey(dto.id())) {
                throw new InvalidRequestException("Milestone " + dto.id() + " is not part of subcontract "
                        + subContract.getId());
            }
            if (!kept.add(dto.id())) {
                throw new InvalidRequestException("Milestone " + dto.id() + " is listed twice");
            }
        }
        List<Long> removed = existing.keySet().stream().filter(id -> !kept.contains(id)).toList();
        if (!removed.isEmpty()) {
            for (SubContractRecords records : contractRecords.orderedStream().toList()) {
                String held = records.recordsHeldAgainstMilestones(removed);
                if (held != null) {
                    throw new InvalidRequestException("A milestone removed from this subcontract has " + held
                            + " recorded against it, so it has to stay. Bills stay attached to their milestone "
                            + "even when cancelled");
                }
            }
            subContract.getMilestones().removeIf(milestone -> removed.contains(milestone.getId()));
        }
        for (ContractMilestoneDto dto : incoming) {
            if (dto.id() != null) {
                copyMilestoneFields(subContract, Objects.requireNonNull(existing.get(dto.id())), dto);
            } else {
                ContractMilestone milestone = new ContractMilestone();
                copyMilestoneFields(subContract, milestone, dto);
                milestone.setOrganization(organization);
                subContract.addMilestone(milestone);
            }
        }
    }

    /**
     * Adds one payment milestone to a sub-contract of the caller's organization, leaving the others as
     * they are, and returns its id. The milestones of a contract are otherwise written through the
     * contract's update, which replaces the whole list; this is for a caller that adds one at a time,
     * such as document ingestion applying an accepted milestone schedule. The caller asks the update
     * endpoint's guard first. A {@code wbsElementId} on the DTO links the payment milestone to its
     * schedule milestone, under the same project check as the contract's own update.
     *
     * @throws ResourceNotFoundException when the sub-contract is not in the caller's organization
     */
    @Transactional
    public Long addMilestone(Long subContractId, ContractMilestoneDto dto) {
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        SubContract subContract = subContractRepository.findByIdAndOrganization_Id(subContractId, organization.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Sub-contract " + subContractId + " was not found"));
        ContractMilestone milestone = new ContractMilestone();
        copyMilestoneFields(subContract, milestone, dto);
        if (milestone.getStatus() == null) {
            milestone.setStatus("PENDING");
        }
        milestone.setOrganization(organization);
        subContract.addMilestone(milestone);
        // save merges a contract read in this transaction, which persists a copy of the new milestone; the
        // id is on the copy, the last one in the merged contract's list.
        List<ContractMilestone> saved = subContractRepository.saveAndFlush(subContract).getMilestones();
        return saved.get(saved.size() - 1).getId();
    }

    private void copyMilestoneFields(SubContract subContract, ContractMilestone milestone, ContractMilestoneDto dto) {
        milestone.setName(dto.name());
        milestone.setDescription(dto.description());
        milestone.setTargetDate(dto.targetDate());
        milestone.setCompletionDate(dto.completionDate());
        milestone.setPaymentPercentage(dto.paymentPercentage());
        milestone.setAmount(dto.amount());
        milestone.setStatus(dto.status());
        milestone.setWbsElementId(requireScheduleMilestone(subContract, dto.wbsElementId()));
    }

    /**
     * The schedule milestone a payment milestone points at must be a WBS element of the contract's
     * project, checked the same way as a BOQ item's activity. A contract with no project can link none.
     */
    private Long requireScheduleMilestone(SubContract subContract, Long wbsElementId) {
        if (wbsElementId == null) {
            return null;
        }
        WbsElement element = wbsElements.findByIdAndOrganization_Id(wbsElementId, subContract.getOrganization().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule element " + wbsElementId
                        + " was not found in this organization"));
        if (subContract.getProjectId() == null || !subContract.getProjectId().equals(element.getProject().getId())) {
            throw new InvalidRequestException("Schedule element " + element.getWbsCode()
                    + " is not part of this contract's project");
        }
        return element.getId();
    }

    /** Builds and attaches the milestones, wiring each child's back-reference and organization. */
    private void applyMilestones(SubContract subContract,
                                 List<ContractMilestoneDto> milestoneDtos,
                                 Organization organization) {
        if (milestoneDtos == null) {
            return;
        }
        for (ContractMilestoneDto milestoneDto : milestoneDtos) {
            ContractMilestone milestone = new ContractMilestone();
            copyMilestoneFields(subContract, milestone, milestoneDto);
            milestone.setOrganization(organization);
            subContract.addMilestone(milestone);
        }
    }

    /**
     * Builds a lower-cased {@code %...%} LIKE pattern for the search term, or null
     * when blank. The pattern is assembled here rather than with SQL {@code CONCAT}
     * so no null bind lands inside a {@code ||}, which CockroachDB mistypes as bytes.
     */
    private static String searchPattern(String value) {
        return (value == null || value.isBlank()) ? null : "%" + value.trim().toLowerCase(Locale.ROOT) + "%";
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
