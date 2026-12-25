package org.tornotron.echno_backend.modules.inspections.events;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.modules.inspections.domain.InspectionEvent;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionEventDto;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionEventFilter;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionEventRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.NcrRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.ReinspectionRepository;
import org.tornotron.echno_backend.user.UserRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The read side of the event log. Every read is organization-explicit on top of the
 * {@code orgFilter}, and a timeline for a record the tenant does not hold is a 404 rather than
 * an empty page, so a guessed id learns nothing.
 */
@Service
@RequiredArgsConstructor
public class InspectionEventService {

    private final InspectionEventRepository events;
    private final InspectionRepository inspectionRepo;
    private final NcrRepository ncrRepo;
    private final ReinspectionRepository reinspectionRepo;
    private final EmployeeRepository employees;
    private final UserRepository users;

    /** How an actor with no employee record is written; see {@link InspectionEventRecorder}. */
    private static final String USER_PREFIX = "user:";

    /** The whole timeline of one inspection: itself, its items, defects, NCRs and reinspections. */
    @Transactional(readOnly = true)
    public Page<InspectionEventDto> inspectionTimeline(UUID inspectionId, Pageable pageable) {
        return inspectionTimeline(inspectionId, true, pageable);
    }

    /** As above, dropping the events of a model's detections when the caller may not see those. */
    @Transactional(readOnly = true)
    public Page<InspectionEventDto> inspectionTimeline(UUID inspectionId, boolean includeDetections, Pageable pageable) {
        Long orgId = TenantContext.getCurrentOrgId();
        if (!inspectionRepo.existsByIdAndOrganization_Id(inspectionId, orgId)) {
            throw new ResourceNotFoundException("Inspection with ID " + inspectionId + " was not found");
        }
        InspectionEventFilter filter = InspectionEventFilter.forInspection(inspectionId);
        return named(events.search(orgId, includeDetections ? filter : filter.hidingDetections(), pageable), orgId);
    }

    /** The timeline of one NCR, and of the reinspections raised on it once those exist. */
    @Transactional(readOnly = true)
    public Page<InspectionEventDto> ncrTimeline(UUID ncrId, Pageable pageable) {
        Long orgId = TenantContext.getCurrentOrgId();
        if (!ncrRepo.existsByIdAndOrganization_Id(ncrId, orgId)) {
            throw new ResourceNotFoundException("NCR with ID " + ncrId + " was not found");
        }
        List<UUID> subjects = new ArrayList<>();
        subjects.add(ncrId);
        subjects.addAll(reinspectionRepo.findIdsByNcrIdAndOrganizationId(ncrId, orgId));
        return named(events.search(orgId,
                new InspectionEventFilter(null, null, subjects, null, null, null, null, null),
                pageable), orgId);
    }

    /** The project-wide log, narrowed by whatever the caller names. */
    @Transactional(readOnly = true)
    public Page<InspectionEventDto> search(Long projectId,
                                           InspectionEventSubjectType subjectType,
                                           String eventType,
                                           String actorId,
                                           LocalDateTime from,
                                           LocalDateTime to,
                                           Pageable pageable) {
        return search(projectId, subjectType, eventType, actorId, from, to, true, pageable);
    }

    /** As above, dropping the events of a model's detections when the caller may not see those. */
    @Transactional(readOnly = true)
    public Page<InspectionEventDto> search(Long projectId,
                                           InspectionEventSubjectType subjectType,
                                           String eventType,
                                           String actorId,
                                           LocalDateTime from,
                                           LocalDateTime to,
                                           boolean includeDetections,
                                           Pageable pageable) {
        InspectionEventFilter filter = new InspectionEventFilter(null, subjectType, null, projectId, eventType,
                actorId, from, to);
        Long orgId = TenantContext.getCurrentOrgId();
        return named(events.search(orgId, includeDetections ? filter : filter.hidingDetections(), pageable), orgId);
    }

    /**
     * The page with each person's name filled in (#1183): one read over employees and one over
     * users for the whole page. A {@code USER} actor is an employee id of this organization, or
     * {@code user:<id>} where the person had no employee record here when they acted; the ids come
     * only from this organization's own events. Other actor types are left unnamed.
     */
    private Page<InspectionEventDto> named(Page<InspectionEvent> page, Long orgId) {
        Set<Long> employeeIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (InspectionEvent e : page) {
            if (e.getActorType() != InspectionEventActorType.USER) {
                continue;
            }
            Long userId = userIdOf(e.getActorId());
            if (userId != null) {
                userIds.add(userId);
            } else {
                Long employeeId = numberOf(e.getActorId());
                if (employeeId != null) {
                    employeeIds.add(employeeId);
                }
            }
        }
        Map<String, String> names = new HashMap<>();
        if (!employeeIds.isEmpty()) {
            employees.findNamesByIds(orgId, employeeIds).stream()
                    .filter(e -> e.getEmployeeName() != null)
                    .forEach(e -> names.put(String.valueOf(e.getId()), e.getEmployeeName()));
        }
        if (!userIds.isEmpty()) {
            users.findDisplayNamesByIdIn(userIds).stream()
                    .filter(u -> u.bestEffortName() != null)
                    .forEach(u -> names.put(USER_PREFIX + u.id(), u.bestEffortName()));
        }
        return page.map(e -> toDto(e,
                e.getActorType() == InspectionEventActorType.USER ? names.get(e.getActorId()) : null));
    }

    private static Long userIdOf(String actorId) {
        return actorId != null && actorId.startsWith(USER_PREFIX)
                ? numberOf(actorId.substring(USER_PREFIX.length()))
                : null;
    }

    private static Long numberOf(String value) {
        if (value == null || !value.matches("\\d{1,18}")) {
            return null;
        }
        return Long.valueOf(value);
    }

    private static InspectionEventDto toDto(InspectionEvent e, String actorName) {
        return new InspectionEventDto(e.getId(), e.getSubjectType(), e.getSubjectId(),
                e.getInspectionId(), e.getProjectId(), e.getEventType(), e.getActorType(),
                e.getActorId(), e.getOccurredAt(), e.getBefore(), e.getAfter(), e.getNote(),
                e.getRequestId(), actorName);
    }
}
