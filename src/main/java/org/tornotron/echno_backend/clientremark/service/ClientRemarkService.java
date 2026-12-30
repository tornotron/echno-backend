package org.tornotron.echno_backend.clientremark.service;

import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.clientremark.ClientRemarkArea;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;
import org.tornotron.echno_backend.clientremark.domain.ClientRemark;
import org.tornotron.echno_backend.clientremark.dto.ClientRemarkDto;
import org.tornotron.echno_backend.clientremark.dto.CreateClientRemarkRequest;
import org.tornotron.echno_backend.clientremark.repository.ClientRemarkRepository;
import org.tornotron.echno_backend.clientremark.spi.ClientRemarkTarget;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.NotificationDraft;
import org.tornotron.echno_backend.leave.NotificationService;
import org.tornotron.echno_backend.leave.enums.NotificationType;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.organization.Organization;

/**
 * Remarks a client or owner leaves on the items they can see, routed to the person responsible.
 *
 * <p>Who may do what:
 * <ul>
 *   <li>Leaving one needs {@code client-remarks:create} on the item's project and a read of the item.
 *       An item the caller cannot read is reported missing.</li>
 *   <li>The author always reads their own remarks; anyone else needs {@code client-remarks:read} on the
 *       remark's project.</li>
 *   <li>Resolving needs {@code client-remarks:resolve} on the project, and the caller must be the person
 *       the remark went to or someone who may change the item. A note is required.</li>
 * </ul>
 *
 * <p>While a remark is open, {@link ClientRemarkGate} holds its item against staff writes when the
 * organization says so. Resolving is the one write on the item's behalf that never goes through it.
 */
@Slf4j
@Service
public class ClientRemarkService {

    private static final int TITLE_MAX = 200;
    private static final int MESSAGE_MAX = 1000;
    private static final int LABEL_MAX = 300;

    private final ClientRemarkRepository remarks;
    private final Map<ClientRemarkItemType, ClientRemarkTarget> targets;
    private final CallerAccess access;
    private final CurrentEmployeeService currentEmployee;
    private final TenantEntityHelper tenantEntityHelper;
    private final EmployeeRepository employees;
    private final NotificationService notifications;

    public ClientRemarkService(ClientRemarkRepository remarks, List<ClientRemarkTarget> targets, CallerAccess access,
                               CurrentEmployeeService currentEmployee, TenantEntityHelper tenantEntityHelper,
                               EmployeeRepository employees, NotificationService notifications) {
        this.remarks = remarks;
        this.targets = new EnumMap<>(ClientRemarkItemType.class);
        targets.forEach(target -> this.targets.put(target.type(), target));
        this.access = access;
        this.currentEmployee = currentEmployee;
        this.tenantEntityHelper = tenantEntityHelper;
        this.employees = employees;
        this.notifications = notifications;
    }

    // ---------------------------------------------------------------------------------------
    // Writes
    // ---------------------------------------------------------------------------------------

    /**
     * Leaves a remark on an item and tells the person responsible for it.
     *
     * @throws ResourceNotFoundException if the item does not exist here or the caller cannot read it
     * @throws AccessDeniedException if the caller may not leave remarks on the item's project
     */
    @Transactional
    public ClientRemarkDto create(CreateClientRemarkRequest request) {
        Organization organization = tenantEntityHelper.resolveCurrentOrganization();
        Employee author = currentEmployee.requireCurrentEmployee("leave a client remark");
        RemarkedItem item = target(request.itemType()).describe(request.itemId().strip())
                .filter(RemarkedItem::callerMayRead)
                .orElseThrow(() -> itemNotFound(request.itemType(), request.itemId()));
        if (item.projectId() == null) {
            throw new InvalidRequestException("This " + item.type().noun() + " is not on a project, so a client "
                    + "remark cannot be left on it.");
        }
        if (!access.canOn(item.projectId(), ClientRemarkArea.AREA, ClientRemarkArea.CREATE)) {
            throw new AccessDeniedException("You may not leave a client remark on this " + item.type().noun()
                    + "'s project.");
        }

        ClientRemark remark = new ClientRemark();
        remark.setOrganization(organization);
        remark.setProjectId(item.projectId());
        remark.setEntityType(item.type());
        remark.setEntityId(item.id());
        remark.setEntityLabel(bounded(item.label() == null ? item.id() : item.label(), LABEL_MAX));
        remark.setAuthorId(author.getId());
        remark.setBody(request.body().strip());
        remark.setStatus(ClientRemarkStatus.OPEN);
        remark.setRoutedTo(item.responsibleId());
        remark.setCreatedAt(LocalDateTime.now());
        ClientRemark saved = remarks.saveAndFlush(remark);
        log.info("Client remark {} left on {} {} by employee {}, routed to {}", saved.getId(), item.type(),
                item.id(), author.getId(), item.responsibleId());

        notifyRouted(saved, item, author);
        return toDto(saved, author.getId());
    }

    /**
     * Resolves an open remark with a note on how it was addressed, and tells its author.
     *
     * @throws ResourceNotFoundException if there is no such remark the caller may read
     * @throws AccessDeniedException if the caller may not resolve it
     * @throws InvalidRequestException if it is already resolved
     */
    @Transactional
    public ClientRemarkDto resolve(UUID id, String note) {
        Employee caller = currentEmployee.requireCurrentEmployee("resolve a client remark");
        ClientRemark remark = remarks.lockByIdAndOrganizationId(id, TenantContext.getCurrentOrgId())
                .filter(found -> mayRead(found, caller.getId()))
                .orElseThrow(() -> remarkNotFound(id));
        if (remark.getStatus() != ClientRemarkStatus.OPEN) {
            throw new InvalidRequestException("Client remark " + id + " is already resolved.");
        }
        if (note == null || note.isBlank()) {
            throw new InvalidRequestException("Say how the remark was addressed: a resolution note is required.");
        }
        if (!access.canOn(remark.getProjectId(), ClientRemarkArea.AREA, ClientRemarkArea.RESOLVE)) {
            throw new AccessDeniedException("You may not resolve client remarks on this project.");
        }
        boolean routedToCaller = caller.getId().equals(remark.getRoutedTo());
        if (!routedToCaller && !callerMayEditItem(remark)) {
            throw new AccessDeniedException("Only the person this remark went to, or someone who may change the "
                    + remark.getEntityType().noun() + ", may resolve it.");
        }

        remark.setStatus(ClientRemarkStatus.RESOLVED);
        remark.setResolutionNote(note.strip());
        remark.setResolvedBy(caller.getId());
        remark.setResolvedAt(LocalDateTime.now());
        ClientRemark saved = remarks.saveAndFlush(remark);
        log.info("Client remark {} on {} {} resolved by employee {}", id, remark.getEntityType(),
                remark.getEntityId(), caller.getId());

        notifyAuthor(saved);
        return toDto(saved, caller.getId());
    }

    // ---------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------

    /**
     * A page of the item's remarks the caller may read, newest first with the id breaking ties.
     * A reader on the item's project sees all of them; an author without that read sees their own.
     */
    @Transactional(readOnly = true)
    public Page<ClientRemarkDto> listForItem(ClientRemarkItemType type, String itemId, ClientRemarkStatus status,
                                             int pageNo, int pageSize) {
        Long me = callerId();
        Specification<ClientRemark> spec = ClientRemarkRepository.inOrganization(TenantContext.getCurrentOrgId())
                .and((root, query, cb) -> cb.and(cb.equal(root.get("entityType"), type),
                        cb.equal(root.get("entityId"), itemId.strip())))
                .and(readable(me));
        return page(spec, status, pageNo, pageSize, me);
    }

    /**
     * A page of the project's remarks the caller may read, newest first with the id breaking ties,
     * optionally only those routed to the caller.
     */
    @Transactional(readOnly = true)
    public Page<ClientRemarkDto> listForProject(Long projectId, ClientRemarkStatus status, boolean routedToMe,
                                                int pageNo, int pageSize) {
        Long me = callerId();
        Specification<ClientRemark> spec = ClientRemarkRepository.inOrganization(TenantContext.getCurrentOrgId())
                .and((root, query, cb) -> cb.equal(root.get("projectId"), projectId))
                .and(readable(me));
        if (routedToMe) {
            spec = spec.and((root, query, cb) -> me == null ? cb.disjunction() : cb.equal(root.get("routedTo"), me));
        }
        return page(spec, status, pageNo, pageSize, me);
    }

    /** One remark the caller may read; otherwise reported missing. */
    @Transactional(readOnly = true)
    public ClientRemarkDto get(UUID id) {
        Long me = callerId();
        return remarks.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .filter(found -> mayRead(found, me))
                .map(found -> toDto(found, me))
                .orElseThrow(() -> remarkNotFound(id));
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    private Page<ClientRemarkDto> page(Specification<ClientRemark> spec, ClientRemarkStatus status, int pageNo,
                                       int pageSize, Long me) {
        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        PageRequest page = PageRequest.of(pageNo, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Page<ClientRemark> rows = remarks.findAll(spec, page);
        Map<Long, String> names = namesFor(rows.getContent());
        return rows.map(row -> toDto(row, me, names));
    }

    /** The remarks the caller reads: those on projects they hold the read on, and their own. */
    private Specification<ClientRemark> readable(Long me) {
        ProjectReach reach = access.projectsReached(ClientRemarkArea.AREA, ClientRemarkArea.READ);
        return (root, query, cb) -> {
            if (reach != null && reach.everything()) {
                return cb.conjunction();
            }
            List<Predicate> anyOf = new ArrayList<>();
            if (reach != null && !reach.projectIds().isEmpty()) {
                anyOf.add(root.get("projectId").in(reach.projectIds()));
            }
            if (me != null) {
                anyOf.add(cb.equal(root.get("authorId"), me));
            }
            return anyOf.isEmpty() ? cb.disjunction() : cb.or(anyOf.toArray(Predicate[]::new));
        };
    }

    private boolean mayRead(ClientRemark remark, Long me) {
        return (me != null && me.equals(remark.getAuthorId()))
                || access.canOn(remark.getProjectId(), ClientRemarkArea.AREA, ClientRemarkArea.READ);
    }

    private boolean callerMayEditItem(ClientRemark remark) {
        ClientRemarkTarget target = targets.get(remark.getEntityType());
        return target != null && target.describe(remark.getEntityId())
                .map(RemarkedItem::callerMayEdit)
                .orElse(false);
    }

    private ClientRemarkTarget target(ClientRemarkItemType type) {
        ClientRemarkTarget target = targets.get(type);
        if (target == null) {
            throw new InvalidRequestException("Remarks cannot be left on a " + type.noun() + " in this installation.");
        }
        return target;
    }

    private Long callerId() {
        return currentEmployee.currentEmployee().map(Employee::getId).orElse(null);
    }

    private void notifyRouted(ClientRemark remark, RemarkedItem item, Employee author) {
        if (remark.getRoutedTo() == null) {
            log.info("Client remark {} on {} {}: nobody responsible could be named, so nobody was told",
                    remark.getId(), item.type(), item.id());
            return;
        }
        String title = "Client remark on " + item.type().noun() + " " + remark.getEntityLabel();
        String message = author.getEmployeeName() + " wrote: " + remark.getBody()
                + " Resolve it with a note before changing the " + item.type().noun() + ".";
        employees.findByIdAndOrganizationId(remark.getRoutedTo(), remark.getOrganization().getId())
                .ifPresent(recipient -> notifications.deliver(recipient, new NotificationDraft(
                        NotificationType.CLIENT_REMARK_RAISED, bounded(title, TITLE_MAX),
                        bounded(message, MESSAGE_MAX), "CLIENT_REMARK", null, item.actionUrl())));
    }

    private void notifyAuthor(ClientRemark remark) {
        String title = "Your remark on " + remark.getEntityType().noun() + " " + remark.getEntityLabel()
                + " was resolved";
        employees.findByIdAndOrganizationId(remark.getAuthorId(), remark.getOrganization().getId())
                .ifPresent(author -> notifications.deliver(author, new NotificationDraft(
                        NotificationType.CLIENT_REMARK_RESOLVED, bounded(title, TITLE_MAX),
                        bounded(remark.getResolutionNote(), MESSAGE_MAX), "CLIENT_REMARK", null, null)));
    }

    private ClientRemarkDto toDto(ClientRemark remark, Long me) {
        return toDto(remark, me, namesFor(List.of(remark)));
    }

    private static ClientRemarkDto toDto(ClientRemark remark, Long me, Map<Long, String> names) {
        return new ClientRemarkDto(remark.getId(), remark.getEntityType(), remark.getEntityId(),
                remark.getEntityLabel(), remark.getProjectId(), remark.getBody(), remark.getStatus(),
                remark.getAuthorId(), names.getOrDefault(remark.getAuthorId(), "Unknown"),
                remark.getRoutedTo(), remark.getRoutedTo() == null ? null : names.get(remark.getRoutedTo()),
                me != null && me.equals(remark.getRoutedTo()), remark.getResolutionNote(),
                remark.getResolvedBy(), remark.getResolvedBy() == null ? null : names.get(remark.getResolvedBy()),
                remark.getResolvedAt(), remark.getCreatedAt());
    }

    private Map<Long, String> namesFor(Collection<ClientRemark> rows) {
        List<Long> ids = rows.stream()
                .flatMap(r -> Stream.of(r.getAuthorId(), r.getRoutedTo(), r.getResolvedBy()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return employees.findNamesByIds(TenantContext.getCurrentOrgId(), ids).stream()
                .filter(name -> name.getEmployeeName() != null)
                .collect(Collectors.toMap(EmployeeRepository.EmployeeName::getId,
                        EmployeeRepository.EmployeeName::getEmployeeName, (a, b) -> a));
    }

    private static String bounded(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    private static ResourceNotFoundException itemNotFound(ClientRemarkItemType type, String id) {
        return new ResourceNotFoundException("No " + type.noun() + " " + id + " that you can see in this organization");
    }

    private static ResourceNotFoundException remarkNotFound(UUID id) {
        return new ResourceNotFoundException("Client remark with ID " + id + " was not found in this organization");
    }
}
