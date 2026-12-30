package org.tornotron.echno_backend.wbs;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.subcontract.SubContract;
import org.tornotron.echno_backend.subcontract.SubContractRepository;
import org.tornotron.echno_backend.wbs.enums.WbsDependencyType;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.wbs.mapper.WbsElementMapper;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.service.ReaderView;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.wbs.dto.*;
import org.tornotron.echno_backend.wbs.enums.WbsStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Manages a project's Work Breakdown Structure tree: element CRUD, moves, and roll-ups.
 *
 * <p>Maintains the parent/child invariants as the tree changes: it keeps each node's level
 * in step with its depth, flips the leaf flag when children are added or removed, and blocks
 * moves that would create a cycle or cross project boundaries. Progress and cost roll up from
 * leaves to their ancestors, progress as a weight-weighted average of children and cost as the
 * sum of child actual costs. Progress can be set directly only on leaf elements. All lookups
 * are scoped to the current organization.
 */
@Service
public class WbsElementService {

    private final WbsElementRepository wbsElementRepository;
    private final ProjectRepository projectRepository;
    private final EmployeeRepository employeeRepository;
    private final WbsElementMapper wbsElementMapper;
    private final WbsDependencyRepository dependencyRepository;
    private final SubContractRepository subContractRepository;
    private final ObjectProvider<WbsActivityRecords> activityRecords;
    private final Clock clock;
    private final ReaderView readerView;

    public WbsElementService(WbsElementRepository wbsElementRepository,
                             ProjectRepository projectRepository,
                             EmployeeRepository employeeRepository,
                             WbsElementMapper wbsElementMapper,
                             WbsDependencyRepository dependencyRepository,
                             SubContractRepository subContractRepository,
                             ObjectProvider<WbsActivityRecords> activityRecords,
                             @WbsScheduleClock Clock clock,
                             ReaderView readerView) {
        this.wbsElementRepository = wbsElementRepository;
        this.projectRepository = projectRepository;
        this.employeeRepository = employeeRepository;
        this.wbsElementMapper = wbsElementMapper;
        this.dependencyRepository = dependencyRepository;
        this.subContractRepository = subContractRepository;
        this.activityRecords = activityRecords;
        this.clock = clock;
        this.readerView = readerView;
    }

    /**
     * Creates a WBS element under a project, optionally nested beneath a parent element.
     *
     * <p>When a parent is given, the new element's level is set one below the parent and the
     * parent is demoted from leaf if it was one. When no parent is given, the element becomes
     * a root at level 0.
     *
     * @param projectId The ID of the project the element belongs to.
     * @param dto The element details, including WBS code, optional parent, dates, budget, weight, and creator.
     * @return The created WBS element DTO.
     * @throws ResourceNotFoundException if the project, the parent element, or the creator employee cannot be found in the organization.
     * @throws DuplicateResourceException if the WBS code already exists in the project.
     * @throws InvalidRequestException if the given parent belongs to a different project.
     */
    @Transactional
    public WbsElementDto createWbsElement(Long projectId, WbsElementCreationDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();

        Project project = projectRepository.findByIdAndOrganization_Id(projectId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization"));

        if (wbsElementRepository.existsByProjectIdAndWbsCode(projectId, dto.wbsCode())) {
            throw new DuplicateResourceException("WBS code '" + dto.wbsCode() + "' already exists in this project");
        }

        WbsElement element = new WbsElement();
        element.setWbsCode(dto.wbsCode());
        element.setTitle(dto.title());
        element.setDescription(dto.description());
        element.setProject(project);
        element.setOrganization(project.getOrganization());

        if (dto.parentId() != null) {
            WbsElement parent = wbsElementRepository.findByIdAndOrganization_Id(dto.parentId(), orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("Parent WBS element with ID " + dto.parentId() + " was not found in this organization"));

            if (!parent.getProject().getId().equals(projectId)) {
                throw new InvalidRequestException("Parent WBS element with ID " + dto.parentId() + " does not belong to project with ID " + projectId);
            }

            element.setParent(parent);
            element.setLevel(parent.getLevel() + 1);

            if (parent.getIsLeaf()) {
                parent.setIsLeaf(false);
                wbsElementRepository.save(parent);
            }
        } else {
            element.setLevel(0);
        }

        element.setSortOrder(dto.sortOrder() != null ? dto.sortOrder() : 0);

        if (dto.status() != null) {
            element.setStatus(WbsStatus.valueOf(dto.status()));
        }

        element.setStartDate(dto.startDate());
        element.setEndDate(dto.endDate());
        element.setIsMilestone(Boolean.TRUE.equals(dto.isMilestone()));
        applyMilestoneDates(element);
        requirePlannedOrder(element);
        element.setResponsibleEmployeeId(requireResponsibleEmployee(dto.responsibleEmployeeId(), orgId));
        element.setResponsibleSubContractId(
                requireResponsibleSubContract(dto.responsibleSubContractId(), projectId, orgId));
        element.setScheduleId(requireFreeScheduleId(blankToNull(dto.scheduleId()), projectId, null));
        element.setWorkPackage(blankToNull(dto.workPackage()));
        element.setDoneBy(blankToNull(dto.doneBy()));

        if (dto.budgetedCost() != null) {
            element.setBudgetedCost(dto.budgetedCost());
        }

        if (dto.weight() != null) {
            element.setWeight(dto.weight());
        }

        if (dto.createdBy() != null) {
            Employee creator = employeeRepository.findByIdAndOrganizationId(dto.createdBy(), orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("Creator (employee) with ID " + dto.createdBy() + " was not found in this organization"));
            element.setCreatedBy(creator);
        }

        WbsElement savedElement = wbsElementRepository.save(element);
        return withDelay(wbsElementMapper.toDto(savedElement));
    }

    /**
     * Creates several WBS elements under a project in one transaction.
     *
     * <p>Each element is created in list order, so a parent must appear before any child that
     * references it. The batch shares the transaction, so a failure on any element rolls back
     * the whole call.
     *
     * @param projectId The ID of the project the elements belong to.
     * @param dto The batch of element creation details.
     * @return The list of created WBS element DTOs.
     * @throws ResourceNotFoundException if a referenced project, parent, or creator cannot be found in the organization.
     * @throws DuplicateResourceException if any WBS code already exists in the project.
     * @throws InvalidRequestException if a referenced parent belongs to a different project.
     */
    @Transactional
    public List<WbsElementDto> bulkCreateWbsElements(Long projectId, WbsBulkCreateDto dto) {
        return dto.elements().stream()
                .map(elementDto -> createWbsElement(projectId, elementDto))
                .collect(Collectors.toList());
    }

    /**
     * Returns a project's WBS as a nested tree of root elements with their descendants.
     *
     * @param projectId The ID of the project whose tree to return.
     * @return The list of root WBS element DTOs, each carrying its children, ordered by sort order.
     * @throws ResourceNotFoundException if no project with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public List<WbsElementDto> getWbsTree(Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();

        if (!projectRepository.existsByIdAndOrganization_Id(projectId, orgId)) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization");
        }

        List<WbsElement> rootElements = wbsElementRepository
                .findByProjectIdAndParentIsNullAndOrganization_IdOrderBySortOrderAscIdAsc(projectId, orgId);

        ReaderView.Reader reader = readerView.reader();
        return rootElements.stream()
                .map(element -> reader.wbs(withDelay(wbsElementMapper.toTreeDto(element))))
                .collect(Collectors.toList());
    }

    /**
     * Returns all WBS elements of a project as a flat list ordered by WBS code.
     *
     * @param projectId The ID of the project whose elements to return.
     * @return The flat list of WBS element DTOs sorted ascending by WBS code.
     * @throws ResourceNotFoundException if no project with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public List<WbsElementFlatDto> getWbsFlatList(Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();

        if (!projectRepository.existsByIdAndOrganization_Id(projectId, orgId)) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization");
        }

        List<WbsElement> elements = wbsElementRepository
                .findByProjectIdAndOrganization_IdOrderByWbsCodeAsc(projectId, orgId);

        return elements.stream()
                .map(wbsElementMapper::toFlatDto)
                .collect(Collectors.toList());
    }

    /**
     * Retrieves a single WBS element by its ID within the current organization.
     *
     * @param elementId The ID of the element to retrieve.
     * @return The WBS element DTO, including its children.
     * @throws ResourceNotFoundException if no element with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public WbsElementDto getWbsElementById(Long elementId) {
        Long orgId = TenantContext.getCurrentOrgId();

        WbsElement element = wbsElementRepository.findByIdAndOrganization_Id(elementId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WBS element with ID " + elementId + " was not found in this organization"));

        return readerView.reader().wbs(withDelay(wbsElementMapper.toTreeDto(element)));
    }

    /**
     * Retrieves one element of a project. An element of another project reads as missing, so a
     * caller allowed to read one project's schedule cannot reach another's by naming its element
     * under the project they may read.
     *
     * @param projectId The project the path names.
     * @param elementId The ID of the element to retrieve.
     * @return The WBS element DTO, including its children.
     * @throws ResourceNotFoundException if the element is not on that project of the organization.
     */
    @Transactional(readOnly = true)
    public WbsElementDto getWbsElementById(Long projectId, Long elementId) {
        Long orgId = TenantContext.getCurrentOrgId();
        return readerView.reader().wbs(withDelay(wbsElementMapper.toTreeDto(requireInProject(elementId, projectId, orgId))));
    }

    /**
     * Applies a partial update to a WBS element, changing only the fields present in the DTO.
     *
     * <p>Progress is a special case: it may be set only on a leaf element, and setting it
     * triggers a progress roll-up to the element's ancestors.
     *
     * @param projectId The project the path names; the element must be on it.
     * @param elementId The ID of the element to update.
     * @param dto The fields to change; null fields are left untouched.
     * @return The updated WBS element DTO.
     * @throws ResourceNotFoundException if the element is not on that project of the organization.
     * @throws InvalidRequestException if progress is set on a non-leaf element.
     */
    @Transactional
    public WbsElementDto updateWbsElement(Long projectId, Long elementId, WbsElementUpdateDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();

        WbsElement element = requireInProject(elementId, projectId, orgId);

        if (dto.title() != null) {
            element.setTitle(dto.title());
        }
        if (dto.description() != null) {
            element.setDescription(dto.description());
        }
        if (dto.status() != null) {
            element.setStatus(WbsStatus.valueOf(dto.status()));
        }
        if (dto.startDate() != null) {
            element.setStartDate(dto.startDate());
        }
        if (dto.endDate() != null) {
            element.setEndDate(dto.endDate());
        }
        if (dto.actualStartDate() != null) {
            element.setActualStartDate(dto.actualStartDate());
        }
        if (dto.actualEndDate() != null) {
            element.setActualEndDate(dto.actualEndDate());
        }
        if (dto.budgetedCost() != null) {
            element.setBudgetedCost(dto.budgetedCost());
        }
        if (dto.weight() != null) {
            element.setWeight(dto.weight());
        }
        if (dto.sortOrder() != null) {
            element.setSortOrder(dto.sortOrder());
        }
        if (dto.forecastEndDate() != null) {
            element.setForecastEndDate(dto.forecastEndDate());
        }
        if (dto.isMilestone() != null) {
            element.setIsMilestone(dto.isMilestone());
        }
        // Checked only when the update touches the plan, so an older row with odd dates can
        // still have its title or owner changed.
        if (dto.startDate() != null || dto.endDate() != null || dto.isMilestone() != null) {
            applyMilestoneDates(element);
            requirePlannedOrder(element);
        }
        if (dto.responsibleEmployeeId() != null) {
            element.setResponsibleEmployeeId(requireResponsibleEmployee(dto.responsibleEmployeeId(), orgId));
        }
        if (dto.responsibleSubContractId() != null) {
            element.setResponsibleSubContractId(requireResponsibleSubContract(
                    dto.responsibleSubContractId(), element.getProject().getId(), orgId));
        }
        // A bean cannot tell absent from null, so an empty string is how these three are cleared.
        if (dto.scheduleId() != null) {
            element.setScheduleId(requireFreeScheduleId(blankToNull(dto.scheduleId()),
                    element.getProject().getId(), element.getId()));
        }
        if (dto.workPackage() != null) {
            element.setWorkPackage(blankToNull(dto.workPackage()));
        }
        if (dto.doneBy() != null) {
            element.setDoneBy(blankToNull(dto.doneBy()));
        }
        if (dto.progress() != null) {
            if (!element.getIsLeaf()) {
                throw new InvalidRequestException("WBS element " + elementId + " is not a leaf element; progress can only be set directly on leaf WBS elements");
            }
            element.setProgress(dto.progress());
            recalculateParentProgress(element.getParent());
        }

        WbsElement savedElement = wbsElementRepository.save(element);
        return withDelay(wbsElementMapper.toDto(savedElement));
    }

    /**
     * Deletes a WBS element and its subtree, then repairs the former parent.
     *
     * <p>After deletion, if the parent has no children left it is marked a leaf again, and the
     * parent's progress is recalculated up the tree.
     *
     * @param projectId The project the path names; the element must be on it.
     * @param elementId The ID of the element to delete.
     * @throws ResourceNotFoundException if the element is not on that project of the organization.
     */
    @Transactional
    public void deleteWbsElement(Long projectId, Long elementId) {
        Long orgId = TenantContext.getCurrentOrgId();

        WbsElement element = requireInProject(elementId, projectId, orgId);

        WbsElement parent = element.getParent();

        List<Long> subtree = new ArrayList<>();
        collectSubtreeIds(element, subtree);
        for (WbsActivityRecords records : activityRecords.orderedStream().toList()) {
            String held = records.recordsHeldAgainst(subtree);
            if (held != null) {
                throw new InvalidRequestException("WBS element " + element.getWbsCode()
                        + " has " + held + " recorded against it or its children and cannot be deleted");
            }
        }

        wbsElementRepository.delete(element);
        wbsElementRepository.flush();

        if (parent != null) {
            List<WbsElement> remainingSiblings = wbsElementRepository
                    .findByParentIdOrderBySortOrderAsc(parent.getId());
            if (remainingSiblings.isEmpty()) {
                parent.setIsLeaf(true);
                wbsElementRepository.save(parent);
            }
            recalculateParentProgress(parent);
        }
    }

    /**
     * Re-parents a WBS element, optionally also changing its WBS code and sort order.
     *
     * <p>Moving to a new parent recomputes the subtree's levels and demotes the new parent from
     * leaf; moving to no parent makes the element a root. The old parent is repaired afterward
     * (marked a leaf if now childless, progress rolled up). A new WBS code must stay unique
     * within the project.
     *
     * @param projectId The project the path names; the element must be on it.
     * @param elementId The ID of the element to move.
     * @param dto The move details: new parent (or none), optional new WBS code, and optional new sort order.
     * @return The moved WBS element DTO.
     * @throws ResourceNotFoundException if the element is not on that project, or the new parent is not in the organization.
     * @throws InvalidRequestException if the new parent is in a different project or is the element's own descendant.
     * @throws DuplicateResourceException if the new WBS code is already used by another element in the project.
     */
    @Transactional
    public WbsElementDto moveWbsElement(Long projectId, Long elementId, WbsMoveDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();

        WbsElement element = requireInProject(elementId, projectId, orgId);

        WbsElement oldParent = element.getParent();

        if (dto.newParentId() != null) {
            WbsElement newParent = wbsElementRepository.findByIdAndOrganization_Id(dto.newParentId(), orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("New parent WBS element with ID " + dto.newParentId() + " was not found in this organization"));

            if (!newParent.getProject().getId().equals(element.getProject().getId())) {
                throw new InvalidRequestException("Cannot move WBS element " + elementId + " to parent " + dto.newParentId() + " because it belongs to a different project");
            }

            if (isDescendantOf(newParent, element)) {
                throw new InvalidRequestException("Cannot move WBS element " + elementId + " under its own descendant " + dto.newParentId());
            }

            element.setParent(newParent);
            recalculateLevels(element, newParent.getLevel() + 1);

            if (newParent.getIsLeaf()) {
                newParent.setIsLeaf(false);
                wbsElementRepository.save(newParent);
            }
        } else {
            element.setParent(null);
            recalculateLevels(element, 0);
        }

        if (dto.newWbsCode() != null) {
            if (wbsElementRepository.existsByProjectIdAndWbsCode(element.getProject().getId(), dto.newWbsCode())) {
                WbsElement existing = wbsElementRepository
                        .findByProjectIdAndWbsCode(element.getProject().getId(), dto.newWbsCode())
                        .orElse(null);
                if (existing != null && !existing.getId().equals(elementId)) {
                    throw new DuplicateResourceException("WBS code '" + dto.newWbsCode() + "' already exists in this project");
                }
            }
            element.setWbsCode(dto.newWbsCode());
        }

        if (dto.newSortOrder() != null) {
            element.setSortOrder(dto.newSortOrder());
        }

        WbsElement savedElement = wbsElementRepository.save(element);

        if (oldParent != null) {
            List<WbsElement> remainingSiblings = wbsElementRepository
                    .findByParentIdOrderBySortOrderAsc(oldParent.getId());
            if (remainingSiblings.isEmpty()) {
                oldParent.setIsLeaf(true);
                wbsElementRepository.save(oldParent);
            }
            recalculateParentProgress(oldParent);
        }

        return withDelay(wbsElementMapper.toDto(savedElement));
    }

    /**
     * Returns a project's leaf WBS elements as a flat list ordered by WBS code.
     *
     * @param projectId The ID of the project whose leaf elements to return.
     * @return The flat list of leaf WBS element DTOs sorted ascending by WBS code.
     * @throws ResourceNotFoundException if no project with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public List<WbsElementFlatDto> getLeafElements(Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();

        if (!projectRepository.existsByIdAndOrganization_Id(projectId, orgId)) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization");
        }

        return wbsElementRepository.findByProjectIdAndIsLeafTrueAndOrganization_IdOrderByWbsCodeAsc(projectId, orgId)
                .stream()
                .map(wbsElementMapper::toFlatDto)
                .collect(Collectors.toList());
    }

    /**
     * Recomputes a WBS element's rolled-up cost and progress from its children.
     *
     * <p>Actual cost is summed recursively from descendant leaves, and progress is recomputed
     * as the weight-weighted average of the element's children. Leaf elements are left as is.
     *
     * @param projectId The project the path names; the element must be on it.
     * @param elementId The ID of the element to recalculate.
     * @return The recalculated WBS element DTO.
     * @throws ResourceNotFoundException if the element is not on that project of the organization.
     */
    @Transactional
    public WbsElementDto recalculateElement(Long projectId, Long elementId) {
        Long orgId = TenantContext.getCurrentOrgId();

        WbsElement element = requireInProject(elementId, projectId, orgId);

        recalculateCosts(element);
        recalculateProgressFromChildren(element);
        WbsElement saved = wbsElementRepository.save(element);

        return withDelay(wbsElementMapper.toDto(saved));
    }

    // ---------------------------------------------------------------- schedule

    /**
     * Returns the project's schedule in one read: every element as a flat row with its dates,
     * milestone flag, responsible party (names resolved) and delay, plus every dependency link.
     *
     * @throws ResourceNotFoundException if no project with the given ID exists in the organization.
     */
    @Transactional(readOnly = true)
    public WbsScheduleDto getSchedule(Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();
        requireProject(projectId, orgId);

        List<WbsElement> elements = wbsElementRepository.findByProjectIdAndOrganization_IdOrderByWbsCodeAsc(projectId, orgId);
        Set<Long> employeeIds = new HashSet<>();
        Set<Long> subContractIds = new HashSet<>();
        for (WbsElement element : elements) {
            if (element.getResponsibleEmployeeId() != null) employeeIds.add(element.getResponsibleEmployeeId());
            if (element.getResponsibleSubContractId() != null) subContractIds.add(element.getResponsibleSubContractId());
        }
        Map<Long, String> employeeNames = new HashMap<>();
        if (!employeeIds.isEmpty()) {
            for (Employee employee : employeeRepository.findAllByIdInAndOrganizationId(employeeIds, orgId)) {
                employeeNames.put(employee.getId(), employee.getEmployeeName());
            }
        }
        Map<Long, String> contractorNames = new HashMap<>();
        for (Long id : subContractIds) {
            subContractRepository.findByIdAndOrganization_Id(id, orgId)
                    .ifPresent(sc -> contractorNames.put(sc.getId(), sc.getContractorName()));
        }

        LocalDate today = LocalDate.now(clock);
        ReaderView.Reader reader = readerView.reader();
        List<WbsElementDto> activities = new ArrayList<>(elements.size());
        for (WbsElement element : elements) {
            activities.add(reader.wbs(wbsElementMapper.toDto(element)).toBuilder()
                    .delayDays(WbsDelay.delayDays(element.getEndDate(), element.getActualEndDate(),
                            element.getForecastEndDate(), today))
                    .responsibleEmployeeName(employeeNames.get(element.getResponsibleEmployeeId()))
                    .responsibleSubContractorName(contractorNames.get(element.getResponsibleSubContractId()))
                    .build());
        }
        List<WbsDependencyDto> dependencies = dependencyRepository.findByProject(projectId, orgId).stream()
                .map(WbsElementService::toDependencyDto)
                .toList();
        return new WbsScheduleDto(activities, dependencies);
    }

    /**
     * Links two activities of a project. Both must be in the project and the link must not close
     * a loop (the predecessor may not already depend, directly or through others, on the
     * successor). No date moves because of the link.
     *
     * @throws ResourceNotFoundException if the project or either activity is not in this organization's project.
     * @throws InvalidRequestException if the activities are the same, or the link would close a loop.
     * @throws DuplicateResourceException if the two are already linked.
     */
    @Transactional
    public WbsDependencyDto addDependency(Long projectId, WbsDependencyCreationDto dto) {
        Long orgId = TenantContext.getCurrentOrgId();
        requireProject(projectId, orgId);
        WbsElement predecessor = requireInProject(dto.predecessorId(), projectId, orgId);
        WbsElement successor = requireInProject(dto.successorId(), projectId, orgId);
        if (predecessor.getId().equals(successor.getId())) {
            throw new InvalidRequestException("An activity cannot depend on itself");
        }
        if (dependencyRepository.existsByPredecessor_IdAndSuccessor_Id(predecessor.getId(), successor.getId())) {
            throw new DuplicateResourceException("Activity " + successor.getWbsCode()
                    + " already depends on " + predecessor.getWbsCode());
        }
        if (reaches(successor.getId(), predecessor.getId(), projectId, orgId)) {
            throw new InvalidRequestException("Linking " + predecessor.getWbsCode() + " before "
                    + successor.getWbsCode() + " would close a loop in the schedule");
        }

        WbsDependency dependency = new WbsDependency();
        dependency.setOrganization(predecessor.getOrganization());
        dependency.setProjectId(projectId);
        dependency.setPredecessor(predecessor);
        dependency.setSuccessor(successor);
        dependency.setType(dto.type() != null ? dto.type() : WbsDependencyType.FS);
        dependency.setLagDays(dto.lagDays() != null ? dto.lagDays() : 0);
        return toDependencyDto(dependencyRepository.save(dependency));
    }

    /**
     * Removes a link between two activities.
     *
     * @throws ResourceNotFoundException if no such link exists in this organization's project.
     */
    @Transactional
    public void removeDependency(Long projectId, Long dependencyId) {
        Long orgId = TenantContext.getCurrentOrgId();
        WbsDependency dependency = dependencyRepository.findScoped(dependencyId, projectId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency " + dependencyId + " was not found in this project"));
        dependencyRepository.delete(dependency);
    }

    /**
     * What a progress inspection establishes about an activity, applied to it. Only the facts
     * given change; planned dates and every other activity stay as they are.
     *
     * @param progress        cumulative percent complete, 0 to 100
     * @param actualStartDate set when the activity has none yet
     * @param actualEndDate   set when the inspection found the activity finished
     * @param forecastEndDate the revised finish, when given
     * @param status          the status the inspection puts the activity in, or null to keep it
     * @return the updated element
     */
    @Transactional
    public WbsElementDto applyInspectedProgress(Long elementId, double progress, LocalDate actualStartDate,
                                                LocalDate actualEndDate, LocalDate forecastEndDate, WbsStatus status) {
        Long orgId = TenantContext.getCurrentOrgId();
        WbsElement element = wbsElementRepository.findByIdAndOrganization_Id(elementId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WBS element with ID " + elementId + " was not found in this organization"));
        if (!element.getIsLeaf()) {
            throw new InvalidRequestException("WBS element " + element.getWbsCode() + " is not a leaf element; progress can only be set directly on leaf WBS elements");
        }
        element.setProgress(progress);
        if (actualStartDate != null && element.getActualStartDate() == null) {
            element.setActualStartDate(actualStartDate);
        }
        if (actualEndDate != null) {
            element.setActualEndDate(actualEndDate);
        }
        if (forecastEndDate != null) {
            element.setForecastEndDate(forecastEndDate);
        }
        if (status != null) {
            element.setStatus(status);
        }
        WbsElement saved = wbsElementRepository.save(element);
        recalculateParentProgress(saved.getParent());
        return withDelay(wbsElementMapper.toDto(saved));
    }

    private static WbsDependencyDto toDependencyDto(WbsDependency d) {
        return new WbsDependencyDto(d.getId(), d.getPredecessor().getId(), d.getPredecessor().getWbsCode(),
                d.getSuccessor().getId(), d.getSuccessor().getWbsCode(), d.getType(), d.getLagDays());
    }

    // Walks the successor links forward from "from"; true when "target" is reached.
    private boolean reaches(Long from, Long target, Long projectId, Long orgId) {
        Map<Long, List<Long>> next = new HashMap<>();
        for (WbsDependency d : dependencyRepository.findByProject(projectId, orgId)) {
            next.computeIfAbsent(d.getPredecessor().getId(), k -> new ArrayList<>()).add(d.getSuccessor().getId());
        }
        Deque<Long> queue = new ArrayDeque<>(List.of(from));
        Set<Long> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            if (current.equals(target)) {
                return true;
            }
            if (seen.add(current)) {
                queue.addAll(next.getOrDefault(current, List.of()));
            }
        }
        return false;
    }

    private void requireProject(Long projectId, Long orgId) {
        if (!projectRepository.existsByIdAndOrganization_Id(projectId, orgId)) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization");
        }
    }

    private WbsElement requireInProject(Long elementId, Long projectId, Long orgId) {
        WbsElement element = wbsElementRepository.findByIdAndOrganization_Id(elementId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WBS element with ID " + elementId + " was not found in this organization"));
        if (!element.getProject().getId().equals(projectId)) {
            throw new ResourceNotFoundException("WBS element with ID " + elementId + " was not found in project " + projectId);
        }
        return element;
    }

    // A milestone is a point: with only one of its dates given, the other takes the same value.
    private static void applyMilestoneDates(WbsElement element) {
        if (!Boolean.TRUE.equals(element.getIsMilestone())) {
            return;
        }
        if (element.getStartDate() == null && element.getEndDate() != null) {
            element.setStartDate(element.getEndDate());
        } else if (element.getEndDate() == null && element.getStartDate() != null) {
            element.setEndDate(element.getStartDate());
        }
        if (element.getStartDate() != null && !element.getStartDate().equals(element.getEndDate())) {
            throw new InvalidRequestException("A milestone's planned start and finish must be the same date");
        }
    }

    private static void requirePlannedOrder(WbsElement element) {
        if (element.getStartDate() != null && element.getEndDate() != null
                && element.getEndDate().isBefore(element.getStartDate())) {
            throw new InvalidRequestException("The planned finish " + element.getEndDate()
                    + " is before the planned start " + element.getStartDate());
        }
    }

    private Long requireResponsibleEmployee(Long employeeId, Long orgId) {
        if (employeeId == null) {
            return null;
        }
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, orgId)
                .orElseThrow(() -> new InvalidRequestException("Employee " + employeeId + " is not an employee of this organization"));
        if (employee.getStatus() != EmployeeStatus.active) {
            throw new InvalidRequestException("Employee " + employeeId + " is not an active employee of this organization");
        }
        return employee.getId();
    }

    private Long requireResponsibleSubContract(Long subContractId, Long projectId, Long orgId) {
        if (subContractId == null) {
            return null;
        }
        SubContract subContract = subContractRepository.findByIdAndOrganization_Id(subContractId, orgId)
                .orElseThrow(() -> new InvalidRequestException("Sub-contract " + subContractId + " is not a sub-contract of this organization"));
        if (subContract.getProjectId() != null && !Objects.equals(subContract.getProjectId(), projectId)) {
            throw new InvalidRequestException("Sub-contract " + subContractId + " belongs to another project");
        }
        return subContract.getId();
    }

    /**
     * Returns the Schedule ID when no other element of the project holds it. {@code selfId} is the
     * element being updated, which may keep its own id; null on create.
     */
    private String requireFreeScheduleId(String scheduleId, Long projectId, Long selfId) {
        if (scheduleId == null) {
            return null;
        }
        wbsElementRepository.findByProjectIdAndScheduleId(projectId, scheduleId)
                .filter(other -> !other.getId().equals(selfId))
                .ifPresent(other -> {
                    throw new DuplicateResourceException("Schedule ID '" + scheduleId
                            + "' is already used by " + other.getWbsCode() + " in this project");
                });
        return scheduleId;
    }

    static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void collectSubtreeIds(WbsElement element, List<Long> into) {
        into.add(element.getId());
        for (WbsElement child : wbsElementRepository.findByParentIdOrderBySortOrderAsc(element.getId())) {
            collectSubtreeIds(child, into);
        }
    }

    private WbsElementDto withDelay(WbsElementDto dto) {
        return withDelay(dto, LocalDate.now(clock));
    }

    private static WbsElementDto withDelay(WbsElementDto dto, LocalDate today) {
        return dto.toBuilder()
                .delayDays(WbsDelay.delayDays(dto.endDate(), dto.actualEndDate(), dto.forecastEndDate(), today))
                .children(dto.children() == null ? null
                        : dto.children().stream().map(child -> withDelay(child, today)).toList())
                .build();
    }

    private void recalculateParentProgress(WbsElement parent) {
        if (parent == null) return;

        recalculateProgressFromChildren(parent);
        wbsElementRepository.save(parent);
        recalculateParentProgress(parent.getParent());
    }

    private void recalculateProgressFromChildren(WbsElement element) {
        if (element.getIsLeaf()) return;

        List<WbsElement> children = wbsElementRepository
                .findByParentIdOrderBySortOrderAsc(element.getId());

        if (children.isEmpty()) return;

        double totalWeight = children.stream()
                .mapToDouble(c -> c.getWeight() != null ? c.getWeight() : 1.0)
                .sum();

        if (totalWeight == 0) return;

        double weightedProgress = children.stream()
                .mapToDouble(c -> {
                    double w = c.getWeight() != null ? c.getWeight() : 1.0;
                    double p = c.getProgress() != null ? c.getProgress() : 0.0;
                    return w * p;
                })
                .sum();

        element.setProgress(Math.round(weightedProgress / totalWeight * 100.0) / 100.0);
    }

    private void recalculateCosts(WbsElement element) {
        if (element.getIsLeaf()) return;

        List<WbsElement> children = wbsElementRepository
                .findByParentIdOrderBySortOrderAsc(element.getId());

        BigDecimal totalActualCost = children.stream()
                .map(c -> {
                    recalculateCosts(c);
                    return c.getActualCost() != null ? c.getActualCost() : BigDecimal.ZERO;
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        element.setActualCost(totalActualCost.setScale(2, RoundingMode.HALF_UP));
    }

    private boolean isDescendantOf(WbsElement candidate, WbsElement ancestor) {
        if (candidate.getId().equals(ancestor.getId())) return true;

        List<WbsElement> children = wbsElementRepository
                .findByParentIdOrderBySortOrderAsc(ancestor.getId());

        for (WbsElement child : children) {
            if (isDescendantOf(candidate, child)) return true;
        }
        return false;
    }

    private void recalculateLevels(WbsElement element, int newLevel) {
        element.setLevel(newLevel);
        List<WbsElement> children = wbsElementRepository
                .findByParentIdOrderBySortOrderAsc(element.getId());
        for (WbsElement child : children) {
            recalculateLevels(child, newLevel + 1);
            wbsElementRepository.save(child);
        }
    }
}
