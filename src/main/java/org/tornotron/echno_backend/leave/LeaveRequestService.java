package org.tornotron.echno_backend.leave;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.payload.PartialUpdateKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.tornotron.echno_backend.leave.mapper.LeaveRequestMapper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberType;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.retry.SqlStateDetector;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveRequestCreationDto;
import org.tornotron.echno_backend.leave.dto.LeaveRequestDto;
import org.tornotron.echno_backend.leave.enums.HalfDayType;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * Manages the leave request lifecycle from draft through submission, cancellation, and withdrawal.
 *
 * <p>On create or submit it validates against policy, computes total days, assigns a per-year
 * sequential request number from the shared document counter, and holds the days as pending while the approval
 * chain runs. Cancellation and withdrawal release the appropriate hold: pending days for an
 * in-flight request, used days for one already approved. Editing is allowed only while a request
 * is still a draft.
 */
@Service
@Validated
@Slf4j
public class LeaveRequestService {

    private final LeaveRequestRepository requestRepository;
    private final DocumentNumberAllocator documentNumberAllocator;
    private final LeavePolicyRepository policyRepository;
    private final LeaveBalanceRepository balanceRepository;
    private final EmployeeRepository employeeRepository;
    private final LeaveApprovalService approvalService;
    private final LeaveRequestValidator leaveRequestValidator;
    private final LeaveRequestMapper leaveRequestMapper;
    private final LeaveAccess leaveAccess;
    private final CurrentEmployeeService currentEmployeeService;
    private final TransactionRetryTemplate retryTemplate;
    private final LeaveCarryService carryService;
    private final LeaveCalendarService calendarService;
    private final LeaveRequestDocumentService documentService;

    public LeaveRequestService(
            LeaveRequestRepository requestRepository,
            DocumentNumberAllocator documentNumberAllocator,
            LeavePolicyRepository policyRepository,
            LeaveBalanceRepository balanceRepository,
            EmployeeRepository employeeRepository,
            LeaveApprovalService approvalService,
            LeaveRequestValidator leaveRequestValidator,
            LeaveRequestMapper leaveRequestMapper,
            LeaveAccess leaveAccess,
            CurrentEmployeeService currentEmployeeService,
            TransactionRetryTemplate retryTemplate,
            LeaveCarryService carryService,
            @Lazy LeaveCalendarService calendarService,
            LeaveRequestDocumentService documentService) {
        this.requestRepository = requestRepository;
        this.documentNumberAllocator = documentNumberAllocator;
        this.policyRepository = policyRepository;
        this.balanceRepository = balanceRepository;
        this.employeeRepository = employeeRepository;
        this.approvalService = approvalService;
        this.leaveRequestValidator = leaveRequestValidator;
        this.leaveRequestMapper = leaveRequestMapper;
        this.leaveAccess = leaveAccess;
        this.currentEmployeeService = currentEmployeeService;
        this.retryTemplate = retryTemplate;
        this.carryService = carryService;
        this.calendarService = calendarService;
        this.documentService = documentService;
    }

    /**
     * Refuses the call unless the caller is the employee the leave belongs to, or holds a role
     * that may act for other people.
     *
     * <p>This has to live here rather than in the {@code @PreAuthorize} guard because the guard
     * can only see what the caller sent. Every one of these endpoints names the employee in a
     * query parameter or a path segment, so a guard reading that parameter checks the caller
     * against a number the caller chose. On create that let any member of the tenant raise leave
     * in a colleague's name; on the request-scoped calls it let any member pass their own
     * employee id alongside somebody else's request id and edit, cancel or withdraw it. The
     * employee id is an argument, not evidence.
     *
     * @param employeeId The employee the leave belongs to, resolved from the record where there
     *     is one rather than taken from the request.
     * @throws AccessDeniedException if the caller is neither that employee nor a leave admin.
     */
    private void requireActorMayActFor(String action, Long employeeId) {
        if (leaveAccess.allowsFor(action, employeeId)) {
            return;
        }
        throw new AccessDeniedException(
                "Leave can only be raised or acted on for yourself, unless your role reaches other "
                        + "employees' leave");
    }

    /**
     * Creates a leave request as a draft, or submits it immediately for approval.
     *
     * <p>Validates the request against the policy, computes total days, and assigns a request
     * number. When submitted immediately the approval chain is started and the days are held as
     * pending, unless the chain resolved to no approvers and auto-approved the request.
     *
     * @param dto The request details, including whether to submit immediately.
     * @param employeeId The ID of the employee the request is for.
     * @return The created request.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     * <p>The transaction is restarted on a serialization abort and on a unique violation, the
     * same as purchase orders: the request number counter is the row two concurrent creates
     * contend on, and a fresh attempt allocates a fresh number instead of answering the user with
     * a conflict they did not cause.
     *
     * @throws AccessDeniedException if the caller is neither the employee the leave belongs to
     *     nor a holder of the system-admin or hr-admin role.
     */
    public LeaveRequestDto createRequest(LeaveRequestCreationDto dto,Long employeeId) {
        requireActorMayActFor(AccessPermission.CREATE, employeeId);

        return retryTemplate.execute(
                "LeaveRequestService.createRequest",
                failure -> SqlStateDetector.carriesSqlState(failure, SqlStateDetector.UNIQUE_VIOLATION),
                () -> createRequestInTransaction(dto, employeeId));
    }

    private LeaveRequestDto createRequestInTransaction(LeaveRequestCreationDto dto, Long employeeId) {

        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(dto.leavePolicyId(),TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + dto.leavePolicyId() + " was not found in this organization"));

        leaveRequestValidator.validate(employee, policy, dto, null);
        documentService.requireNoDocumentsToSubmitImmediately(policy, dto);

        LeaveCharge charge = leaveRequestValidator.charge(
                policy,
                dto.startDate(),
                dto.startHalfDayType(),
                dto.endDate(),
                dto.endHalfDayType());

        Organization organization = employee.getOrganization();
        String requestNumber = generateRequestNumber(organization);

        LeaveRequest request = new LeaveRequest();
        request.setRequestNumber(requestNumber);
        request.setEmployee(employee);
        request.setOrganization(organization);
        request.setLeavePolicy(policy);
        request.setStartDate(dto.startDate());
        request.setStartHalfDayType(dto.startHalfDayType());
        request.setEndDate(dto.endDate());
        request.setEndHalfDayType(dto.endHalfDayType());
        request.setTotalDays(charge.chargedDays());
        request.setDeductionRule(charge.rule());
        request.setReason(dto.reason());
        request.setContactDuringLeave(dto.contactDuringLeave());
        request.setHandoverToId(dto.handoverToId());
        request.setHandoverNotes(dto.handoverNotes());

        if (Boolean.TRUE.equals(dto.submitImmediately())) {
            request.setStatus(LeaveStatus.PENDING_APPROVAL);
        } else {
            request.setStatus(LeaveStatus.DRAFT);
        }

        LeaveRequest saved = requestRepository.save(request);

        if (saved.getStatus() == LeaveStatus.PENDING_APPROVAL) {
            approvalService.initializeApprovalChain(saved);
            if (saved.getStatus() == LeaveStatus.PENDING_APPROVAL) {
                updatePendingBalance(saved, true);
            }
        }

        return leaveRequestMapper.toDto(saved);
    }

    /**
     * Retrieves a single leave request, resolving the handover employee's name when set.
     *
     * <p>Readable by the employee the leave belongs to, everybody named in its approval chain, and
     * the leave administrators. It was gated on the system-admin and hr-admin roles alone, which
     * left the approver unable to open the request they are being asked to decide: this is the read
     * the request detail screen is built on, and the approve, reject and delegate buttons live on
     * that screen. Repairing the action without this would have repaired the endpoint that returns
     * 403 and left the caller unable to reach the form, which is what happened in #666.
     *
     * @param requestId The ID of the leave request.
     * @return The request.
     * @throws ResourceNotFoundException if no request with the given ID exists in this organization.
     * @throws AccessDeniedException if the caller takes no part in this request and holds neither
     *     leave-administrator role.
     */
    @Transactional(readOnly = true)
    public LeaveRequestDto getRequest(Long requestId) {
        LeaveRequest request = requestRepository.findByIdAndOrganization_Id(requestId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));
        approvalService.requireMayReadRequest(request);
        LeaveRequestDto dto = leaveRequestMapper.toDto(request).toBuilder()
                .attachmentCount(documentService.count(request))
                .build();
        // Scoped, like every other employee lookup in this service. handoverToId is a plain
        // scalar that no write path checks against the tenant, so it can name an employee of
        // another organization; findById asks for that row by primary key, which is the one
        // access Hibernate's orgFilter never narrows. What stopped it being a leak is
        // TenantIsolationLoadListener, which denies the foreign row at the load boundary, and
        // the cost of leaning on that is that the denial is an exception: the whole request
        // detail read fails rather than the one name going unresolved. Asking the scoped
        // question instead answers empty, which is what an unresolvable name should look like.
        // See issue #741.
        if (request.getHandoverToId() != null) {
            return employeeRepository.findByIdAndOrganizationId(request.getHandoverToId(), TenantContext.getCurrentOrgId())
                    .map(emp -> dto.toBuilder().handoverToName(emp.getEmployeeName()).build())
                    .orElse(dto);
        }
        return dto;
    }

    /**
     * Lists an employee's leave requests, paginated.
     *
     * @param employeeId The employee's ID.
     * @param pageable The pagination and sort parameters.
     * @return A page of the employee's requests.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getRequestsByEmployee(Long employeeId, Pageable pageable) {
        return requestRepository.findByEmployeeId(employeeId, pageable)
                .map(leaveRequestMapper::toDto);
    }

    /** Newest request first, with the id as tie-break, so a page never reshuffles. */
    private static PageRequest newestFirst(int pageNo, int pageSize) {
        return PageRequest.of(pageNo, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
    }

    /**
     * One page of an employee's leave requests, newest first.
     *
     * @param employeeId The employee who raised the requests.
     * @param pageNo     Zero-based page index.
     * @param pageSize   Rows per page.
     * @return The page of requests.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getRequestsByEmployee(Long employeeId, int pageNo, int pageSize) {
        return getRequestsByEmployee(employeeId, newestFirst(pageNo, pageSize));
    }

    /**
     * One page of an employee's leave requests in one status, newest first.
     *
     * @return The page of requests.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getRequestsByEmployeeAndStatus(Long employeeId, LeaveStatus status,
                                                                int pageNo, int pageSize) {
        return requestRepository.findByEmployeeIdAndStatus(employeeId, status, newestFirst(pageNo, pageSize))
                .map(leaveRequestMapper::toDto);
    }

    /**
     * One page of the current organization's leave requests, newest first.
     *
     * @return The page of requests.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getRequestsByOrganization(int pageNo, int pageSize) {
        return getRequestsByOrganization(pageNo, pageSize, null, null, null);
    }

    /**
     * One page of the current organization's leave requests, newest first, narrowed by any filter
     * given.
     *
     * @param status Only requests in this status, or null for any.
     * @param from Only requests that end on or after this date, or null for no lower bound.
     * @param to Only requests that start on or before this date, or null for no upper bound.
     * @throws InvalidRequestException if {@code from} is after {@code to}.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getRequestsByOrganization(int pageNo, int pageSize, LeaveStatus status,
                                                           LocalDate from, LocalDate to) {
        requireOrderedWindow(from, to);
        return requestRepository.findByOrganizationFiltered(TenantContext.getCurrentOrgId(), status,
                        windowStart(from), windowEnd(to), newestFirst(pageNo, pageSize))
                .map(leaveRequestMapper::toDto);
    }

    /** A date before any leave, standing in for an open lower bound. */
    private static final LocalDate EARLIEST = LocalDate.of(1900, 1, 1);
    /** A date after any leave, standing in for an open upper bound. */
    private static final LocalDate LATEST = LocalDate.of(9999, 12, 31);

    private static LocalDate windowStart(LocalDate from) {
        return from != null ? from : EARLIEST;
    }

    private static LocalDate windowEnd(LocalDate to) {
        return to != null ? to : LATEST;
    }

    private static void requireOrderedWindow(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidRequestException("'from' (" + from + ") must not be after 'to' (" + to + ")");
        }
    }

    /**
     * One page of the requests waiting on the signed-in caller, newest first.
     *
     * @return The page of requests.
     */
    @Transactional(readOnly = true)
    public Page<LeaveRequestDto> getPendingApprovals(int pageNo, int pageSize) {
        return requestRepository.findByCurrentApproverIdAndStatus(
                        callerEmployeeId("read your approval queue"), LeaveStatus.PENDING_APPROVAL,
                        newestFirst(pageNo, pageSize))
                .map(leaveRequestMapper::toDto);
    }

    /**
     * Lists an employee's leave requests filtered by status.
     *
     * @param employeeId The employee's ID.
     * @param status The status to filter by.
     * @return The matching requests.
     */
    @Transactional(readOnly = true)
    public List<LeaveRequestDto> getRequestsByEmployeeAndStatus(Long employeeId, LeaveStatus status) {
        return requestRepository.findByEmployeeIdAndStatus(employeeId, status)
                .stream()
                .map(leaveRequestMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Lists every leave request in the current organization.
     *
     * @return All requests for the current tenant.
     */
    @Transactional(readOnly = true)
    public List<LeaveRequestDto> getRequestsByOrganization() {
        return requestRepository.findByOrganizationId(TenantContext.getCurrentOrgId())
                .stream()
                .map(leaveRequestMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Every leave request in the current organization, newest first, narrowed by any filter given.
     * See {@link #getRequestsByOrganization(int, int, LeaveStatus, LocalDate, LocalDate)} for the
     * filters.
     */
    @Transactional(readOnly = true)
    public List<LeaveRequestDto> getRequestsByOrganization(LeaveStatus status, LocalDate from, LocalDate to) {
        if (status == null && from == null && to == null) {
            return getRequestsByOrganization();
        }
        requireOrderedWindow(from, to);
        return requestRepository.findByOrganizationFiltered(TenantContext.getCurrentOrgId(), status,
                        windowStart(from), windowEnd(to),
                        Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")))
                .stream()
                .map(leaveRequestMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * The caller's own approval queue: the requests waiting on a decision from them right now.
     *
     * <p>The approver used to be a query parameter under a guard that only asked whether the
     * caller held the system-admin or hr-admin role, which is the same shape settled on the rest
     * of this service: the guard checks a role, the query reads a number the caller chose, and
     * nothing ties the two together. So an administrator read any colleague's queue by asking for
     * it, while the people who actually hold these decisions, the managers an approval chain is
     * built from, could not read their own at all. A queue is the caller's own by definition.
     *
     * @return The requests where the caller is the current, pending approver.
     * @throws AccessDeniedException if the caller has no employee record here, so there is no
     *     queue to serve.
     */
    @Transactional(readOnly = true)
    public List<LeaveRequestDto> getPendingApprovals() {
        return requestRepository.findByCurrentApproverIdAndStatus(
                        callerEmployeeId("read your approval queue"), LeaveStatus.PENDING_APPROVAL)
                .stream()
                .map(leaveRequestMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Every request the caller has taken part in at any level, past or present.
     *
     * <p>This is what an approver's own decision history is read from, and it took the approver as
     * a parameter for the same reason and with the same consequence as the queue above.
     *
     * @return The distinct requests the caller participated in.
     * @throws AccessDeniedException if the caller has no employee record here.
     */
    @Transactional(readOnly = true)
    public List<LeaveRequestDto> getRequestsByApprover() {
        return requestRepository.findDistinctByApproverParticipation(
                        callerEmployeeId("read the requests you have acted on"))
                .stream()
                .map(leaveRequestMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * How many requests are waiting on the caller, for the badge a phone draws on the menu.
     *
     * @return The number of requests pending the caller's decision.
     * @throws AccessDeniedException if the caller has no employee record here.
     */
    @Transactional(readOnly = true)
    public long getPendingApprovalCount() {
        return requestRepository.countByCurrentApproverIdAndStatus(
                callerEmployeeId("count your approval queue"), LeaveStatus.PENDING_APPROVAL);
    }

    private Long callerEmployeeId(String action) {
        return currentEmployeeService.requireCurrentEmployee(action).getId();
    }

    /**
     * Applies a partial update to a draft request and recomputes its total days.
     *
     * <p>Only the supplied keys are changed; unrecognized keys are ignored. Editing is rejected
     * once the request has left draft status.
     *
     * @param requestId The ID of the request to update.
     * @param updates A map of field names to new values.
     * @return The updated request.
     * @throws ResourceNotFoundException if no request with the given ID exists in this organization.
     * @throws InvalidRequestException if the request is not in draft status.
     * @throws AccessDeniedException if the caller is neither the employee the leave belongs to
     *     nor a holder of the system-admin or hr-admin role.
     */
    @Transactional
    public LeaveRequestDto updateRequest(Long requestId, Map<String, Object> updates) {
        LeaveRequest request = requestRepository.findByIdAndOrganization_Id(requestId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));

        requireActorMayActFor(AccessPermission.EDIT, request.getEmployee().getId());

        if (request.getStatus() != LeaveStatus.DRAFT) {
            throw new InvalidRequestException(
                    "Leave request " + requestId + " cannot be updated (current status: " + request.getStatus() + "); only draft requests can be updated");
        }

        updates.forEach((key, value) -> {
            switch (key) {
                case "startDate" -> request.setStartDate(requireLeaveDate(value, "startDate"));
                case "startHalfDayType" -> request.setStartHalfDayType(
                        value != null ? HalfDayType.valueOf((String) value) : null);
                case "endDate" -> request.setEndDate(requireLeaveDate(value, "endDate"));
                case "endHalfDayType" -> request.setEndHalfDayType(
                        value != null ? HalfDayType.valueOf((String) value) : null);
                case "reason" -> request.setReason((String) value);
                case "contactDuringLeave" -> request.setContactDuringLeave((String) value);
                case "handoverToId" -> request.setHandoverToId(
                        value != null ? ((Number) value).longValue() : null);
                case "handoverNotes" -> request.setHandoverNotes((String) value);
                // Nothing is dropped on purpose here: echno-core sends this endpoint no key it
                // does not declare. See echno-core#57.
                default -> PartialUpdateKeys.reportUnknown(log, "leave request", requestId, key);
            }
        });

        applyCharge(request);

        LeaveRequest saved = requestRepository.save(request);
        return leaveRequestMapper.toDto(saved);
    }

    /**
     * Reads one of the two date keys of a partial leave-request update.
     *
     * <p>Null is refused rather than applied. Both columns are {@code NOT NULL}, and
     * {@code calculateTotalDays} runs over both dates after the switch, so a cleared one could not
     * be saved or counted. Before this refusal existed the branch reached
     * {@code LocalDate.parse(null)} and answered 500, and an unparseable string answered 500 too,
     * since {@code DateTimeParseException} is not an {@code IllegalArgumentException} and reached
     * no handler. See #645.
     *
     * @param value The raw map value: an ISO date string, an already-typed date, or null.
     * @param field The key's name, used in the message.
     * @return The parsed date.
     * @throws InvalidRequestException if the value is null, not a date, or unparseable.
     */
    private LocalDate requireLeaveDate(Object value, String field) {
        if (value == null) {
            throw new InvalidRequestException(
                    "A leave request must have both dates; " + field + " cannot be cleared");
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (!(value instanceof String text)) {
            throw new InvalidRequestException(
                    field + " must be an ISO date, for example 2026-09-05");
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException(
                    field + " must be an ISO date, for example 2026-09-05, but got \"" + text + "\"");
        }
    }


    /**
     * Submits a draft request for approval, validating it and holding its days as pending.
     *
     * <p>Re-validates against the policy, starts the approval chain, and marks the days pending
     * unless the chain auto-approved the request because it resolved to no approvers.
     *
     * @param requestId The ID of the request to submit.
     * @return The submitted request.
     * @throws ResourceNotFoundException if no request with the given ID exists in this organization.
     * @throws InvalidRequestException if the request is not in draft status.
     * @throws AccessDeniedException if the caller is neither the employee the leave belongs to
     *     nor a holder of the system-admin or hr-admin role.
     */
    @Transactional
    public LeaveRequestDto submitRequest(Long requestId) {
        LeaveRequest request = requestRepository.findByIdAndOrganization_Id(requestId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));

        requireActorMayActFor(AccessPermission.EDIT, request.getEmployee().getId());

        if (request.getStatus() != LeaveStatus.DRAFT) {
            throw new InvalidRequestException(
                    "Leave request " + requestId + " cannot be submitted (current status: " + request.getStatus() + "); only draft requests can be submitted");
        }

        leaveRequestValidator.validate(
                request.getEmployee(),
                request.getLeavePolicy(),
                createDtoFromRequest(request),
                request.getId());
        documentService.requireDocumentsToSubmit(request);

        // A draft may be older than the policy's current treatment, so the charge is settled at
        // the moment the request is submitted and the balance hold is taken.
        applyCharge(request);
        request.setStatus(LeaveStatus.PENDING_APPROVAL);
        LeaveRequest saved = requestRepository.save(request);

        approvalService.initializeApprovalChain(saved);
        if (saved.getStatus() == LeaveStatus.PENDING_APPROVAL) {
            updatePendingBalance(saved, true);
        }

        return leaveRequestMapper.toDto(saved);
    }

    /**
     * Cancels a request and restores whichever balance hold it was carrying.
     *
     * <p>A request that was pending approval has its pending days released; one that was already
     * approved has its used days restored. Requests already cancelled or rejected cannot be cancelled.
     *
     * @param requestId The ID of the request to cancel.
     * @param reason The cancellation reason to record.
     * @return The cancelled request.
     * @throws ResourceNotFoundException if no request with the given ID exists in this organization.
     * @throws InvalidRequestException if the request is already cancelled or rejected.
     * @throws AccessDeniedException if the caller is neither the employee the leave belongs to
     *     nor a holder of the system-admin or hr-admin role.
     */
    @Transactional
    public LeaveRequestDto cancelRequest(Long requestId, String reason) {
        LeaveRequest request = requestRepository.findByIdAndOrganization_Id(requestId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));

        requireActorMayActFor(AccessPermission.EDIT, request.getEmployee().getId());

        if (request.getStatus() == LeaveStatus.CANCELLED ||
            request.getStatus() == LeaveStatus.REJECTED) {
            throw new InvalidRequestException(
                    "Leave request " + requestId + " is already " + request.getStatus().toString().toLowerCase() + " and cannot be cancelled again");
        }

        LeaveStatus previousStatus = request.getStatus();
        request.setStatus(LeaveStatus.CANCELLED);
        request.setCancelledAt(java.time.LocalDateTime.now());
        request.setCancellationReason(reason);
        request.setCurrentApprover(null);

        LeaveRequest saved = requestRepository.save(request);

        if (previousStatus == LeaveStatus.PENDING_APPROVAL) {
            updatePendingBalance(saved, false);
        } else if (previousStatus == LeaveStatus.APPROVED) {
            restoreUsedBalance(saved);
            // An approved request has its days on the leave calendar, which is what "on leave on
            // a date" is read from, and its whole days on attendance as LEAVE. A cancelled leave
            // is no longer taken, so both come off.
            calendarService.releaseLeaveDays(saved);
        }

        return leaveRequestMapper.toDto(saved);
    }

    /**
     * Withdraws a draft or pending request, releasing any pending balance hold.
     *
     * <p>Applies only before a decision is reached; a pending request's held days are released
     * before it moves to withdrawn.
     *
     * @param requestId The ID of the request to withdraw.
     * @return The withdrawn request.
     * @throws ResourceNotFoundException if no request with the given ID exists in this organization.
     * @throws InvalidRequestException if the request is neither draft nor pending approval.
     * @throws AccessDeniedException if the caller is neither the employee the leave belongs to
     *     nor a holder of the system-admin or hr-admin role.
     */
    @Transactional
    public LeaveRequestDto withdrawRequest(Long requestId) {
        LeaveRequest request = requestRepository.findByIdAndOrganization_Id(requestId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));

        requireActorMayActFor(AccessPermission.EDIT, request.getEmployee().getId());

        if (request.getStatus() != LeaveStatus.DRAFT &&
            request.getStatus() != LeaveStatus.PENDING_APPROVAL) {
            throw new InvalidRequestException(
                    "Leave request " + requestId + " cannot be withdrawn (current status: " + request.getStatus() + "); only draft or pending requests can be withdrawn");
        }

        if (request.getStatus() == LeaveStatus.PENDING_APPROVAL) {
            updatePendingBalance(request, false);
        }

        request.setStatus(LeaveStatus.WITHDRAWN);
        request.setCurrentApprover(null);

        LeaveRequest saved = requestRepository.save(request);
        return leaveRequestMapper.toDto(saved);
    }

    /** Overlapping leave dates for an employee. Delegates to {@link LeaveRequestValidator}. */
    public List<LocalDate> getConflictingDates(Long employeeId, LocalDate startDate, LocalDate endDate) {
        return leaveRequestValidator.getConflictingDates(employeeId, startDate, endDate);
    }

    /** Overlapping leave dates, excluding one request. Delegates to {@link LeaveRequestValidator}. */
    public List<LocalDate> getConflictingDates(Long employeeId, LocalDate startDate, LocalDate endDate, Long excludeRequestId) {
        return leaveRequestValidator.getConflictingDates(employeeId, startDate, endDate, excludeRequestId);
    }

    /** Number of leave days in the range. Delegates to {@link LeaveRequestValidator}. */
    public double calculateTotalDays(
            LocalDate startDate,
            HalfDayType startType,
            LocalDate endDate,
            HalfDayType endType) {
        return leaveRequestValidator.calculateTotalDays(startDate, startType, endDate, endType);
    }

    /**
     * What a request over the range would cost, under the named policy's weekend and holiday
     * treatment, or counted end to end when no policy is named.
     *
     * @param leavePolicyId The policy, or null.
     * @return The charge.
     * @throws ResourceNotFoundException if the policy is not in this organization.
     */
    @Transactional(readOnly = true)
    public LeaveCharge charge(Long leavePolicyId, LocalDate startDate, HalfDayType startType,
                              LocalDate endDate, HalfDayType endType) {
        LeavePolicy policy = null;
        if (leavePolicyId != null) {
            policy = policyRepository.findByIdAndOrganization_Id(leavePolicyId, TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Leave policy with ID " + leavePolicyId + " was not found in this organization"));
        }
        return leaveRequestValidator.charge(policy, startDate, startType, endDate, endType);
    }

    private void applyCharge(LeaveRequest request) {
        LeaveCharge charge = leaveRequestValidator.charge(
                request.getLeavePolicy(),
                request.getStartDate(),
                request.getStartHalfDayType(),
                request.getEndDate(),
                request.getEndHalfDayType());
        request.setTotalDays(charge.chargedDays());
        request.setDeductionRule(charge.rule());
    }

    /**
     * Issues the request number from the shared document counter, starting above the highest
     * sequence the organization already holds. Restored or seeded rows used to sit ahead of the
     * counter, and because a collision rolled the counter back with the rest of the create, every
     * later attempt proposed the same taken number.
     */
    private String generateRequestNumber(Organization organization) {
        Long organizationId = organization.getId();
        return documentNumberAllocator.allocateAbove(
                DocumentNumberType.LEAVE_REQUEST,
                organizationId,
                () -> requestRepository.findHighestRequestSequence(organizationId),
                null);
    }

    private void updatePendingBalance(LeaveRequest request, boolean add) {
        int year = LeaveYear.endingYear(request.getLeavePolicy(), request.getStartDate());

        balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                        request.getEmployee().getId(),
                        request.getLeavePolicy().getId(),
                        year)
                .ifPresent(balance -> {
                    if (add) {
                        balance.setPending(balance.getPending() + request.getTotalDays());
                    } else {
                        balance.setPending(Math.max(0, balance.getPending() - request.getTotalDays()));
                    }
                    balanceRepository.save(balance);
                });
    }

    private void restoreUsedBalance(LeaveRequest request) {
        int year = LeaveYear.endingYear(request.getLeavePolicy(), request.getStartDate());
        Long employeeId = request.getEmployee().getId();
        Long policyId = request.getLeavePolicy().getId();

        // With carry reconciliation on, the cancelled days may have consumed carried credit
        // before its expiry. A closed cycle is never reconciled on read, so rebuild its expiry
        // here, under the row lock the carry service requires.
        boolean reconcile = carryService.isEnabled();
        (reconcile
                ? balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year)
                : balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year))
                .ifPresent(balance -> {
                    balance.setUsed(Math.max(0, balance.getUsed() - request.getTotalDays()));
                    balanceRepository.save(balance);
                    if (reconcile) {
                        carryService.afterApproval(balance, carryService.today());
                    }
                });
    }

    private LeaveRequestCreationDto createDtoFromRequest(LeaveRequest request) {
        return new LeaveRequestCreationDto(
                request.getLeavePolicy().getId(),
                request.getStartDate(),
                request.getStartHalfDayType(),
                request.getEndDate(),
                request.getEndHalfDayType(),
                request.getReason(),
                null,
                null,
                null,
                null);
    }
}
