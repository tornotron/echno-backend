package org.tornotron.echno_backend.leave;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentCreationDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentDto;
import org.tornotron.echno_backend.leave.enums.EncashmentStatus;
import org.tornotron.echno_backend.leave.mapper.EarnedLeaveMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Earned Leave encashment: an employee asks to be paid for Earned Leave days once the balance has
 * reached the organization's threshold, and HR or an organization admin (whoever may adjust leave
 * balances) approves or rejects. Approval takes the days off the balance through the leave ledger.
 *
 * <p>Echno records the request and the decision only. The payment is made outside Echno: nothing
 * here posts to payroll or to the journal. An approval is not reversed here: HR corrects one with a
 * manual balance adjustment.
 */
@Service
public class LeaveEncashmentService {

    private static final String PENDING_EXISTS =
            "This employee already has an encashment request waiting for a decision. Wait for it to be "
                    + "decided, or cancel it, before asking again.";

    private final LeaveEncashmentRepository encashmentRepository;
    private final EmployeeRepository employeeRepository;
    private final EarnedLeaveSettingsService settingsService;
    private final LeaveBalanceService balanceService;
    private final CurrentEmployeeService currentEmployee;
    private final LeaveAccess leaveAccess;
    private final EarnedLeaveMapper mapper;
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    public LeaveEncashmentService(LeaveEncashmentRepository encashmentRepository,
                                  EmployeeRepository employeeRepository,
                                  EarnedLeaveSettingsService settingsService,
                                  LeaveBalanceService balanceService,
                                  CurrentEmployeeService currentEmployee,
                                  LeaveAccess leaveAccess,
                                  EarnedLeaveMapper mapper) {
        this.encashmentRepository = encashmentRepository;
        this.employeeRepository = employeeRepository;
        this.settingsService = settingsService;
        this.balanceService = balanceService;
        this.currentEmployee = currentEmployee;
        this.leaveAccess = leaveAccess;
        this.mapper = mapper;
    }

    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /**
     * Records a request to encash {@code days} of the employee's Earned Leave.
     *
     * @throws InvalidRequestException if encashment is off or has no policy, the days are not in
     *     half-day steps or are above the per-request cap, the balance is below the threshold, the
     *     days are more than the employee can draw on, or a request is already pending.
     */
    @Transactional
    public LeaveEncashmentDto request(LeaveEncashmentCreationDto dto) {
        Long organizationId = TenantContext.getCurrentOrgId();
        Employee employee = employeeRepository.findByIdAndOrganizationId(dto.employeeId(), organizationId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + dto.employeeId() + " was not found in this organization"));
        EarnedLeaveSettings settings = settingsService.effectiveSettings();
        LeavePolicy policy = settings.getLeavePolicy();
        if (!Boolean.TRUE.equals(settings.getEncashmentEnabled()) || policy == null) {
            throw new InvalidRequestException("Earned Leave encashment is turned off for this organization");
        }
        double days = dto.days();
        LeaveDays.requireHalfDayStep(days, "days");
        Double cap = settings.getEncashmentMaxDaysPerRequest();
        if (cap != null && days > cap) {
            throw new InvalidRequestException("One request can encash at most " + days(cap) + " days");
        }
        if (encashmentRepository.existsByEmployeeIdAndStatus(employee.getId(), EncashmentStatus.PENDING)) {
            throw new LeaveEncashmentConflictException(PENDING_EXISTS);
        }

        LeaveBalanceDto balance = balanceService.getOrCalculateBalance(employee.getId(), policy.getId(), null);
        double available = balance.available() == null ? 0.0 : balance.available();
        double threshold = settings.getEncashmentThreshold();
        if (available < threshold) {
            throw new InvalidRequestException("Encashment opens once the " + policy.getLeaveTypeName()
                    + " balance reaches " + days(threshold) + " days; it is " + days(available) + " days now");
        }
        double bookable = balance.bookable() == null ? available : balance.bookable();
        if (days > bookable) {
            throw new InvalidRequestException("Cannot encash " + days(days) + " days: " + days(bookable)
                    + " days can be drawn on now, after leave already requested");
        }

        LeaveEncashment encashment = new LeaveEncashment();
        encashment.setOrganization(employee.getOrganization());
        encashment.setEmployee(employee);
        encashment.setLeavePolicy(policy);
        encashment.setDays(days);
        encashment.setBalanceAtRequest(available);
        encashment.setStatus(EncashmentStatus.PENDING);
        encashment.setNote(dto.note());
        encashment.setRequestedById(currentEmployee.currentEmployee().map(Employee::getId).orElse(null));
        encashment.setRequestedAt(LocalDateTime.now(siteClock));
        try {
            return mapper.toEncashmentDto(encashmentRepository.saveAndFlush(encashment));
        } catch (DataIntegrityViolationException e) {
            // A concurrent request won the one-pending-per-employee index between the check and the insert.
            throw new LeaveEncashmentConflictException(PENDING_EXISTS);
        }
    }

    /**
     * Approves a pending request and takes its days off the Earned Leave balance as one ENCASHMENT
     * ledger row. Nobody approves their own request.
     *
     * @throws InvalidRequestException if the request is not pending or the balance can no longer
     *     cover the days.
     */
    @Transactional
    public LeaveEncashmentDto approve(UUID id, String note) {
        LeaveEncashment encashment = lockPending(id);
        Employee approver = decider(encashment, "approve this encashment request");
        // The balance can have moved since the request (leave approved, an adjustment). Below the
        // threshold the request no longer qualifies; HR rejects it or the employee asks again later.
        LeaveBalanceDto balance = balanceService.getOrCalculateBalance(encashment.getEmployee().getId(),
                encashment.getLeavePolicy().getId(), null);
        double available = balance.available() == null ? 0.0 : balance.available();
        double threshold = settingsService.effectiveSettings().getEncashmentThreshold();
        if (available < threshold) {
            throw new LeaveEncashmentConflictException("The " + encashment.getLeavePolicy().getLeaveTypeName()
                    + " balance is " + days(available) + " days, below the encashment threshold of "
                    + days(threshold) + " days, so this request can no longer be approved. Reject it instead.");
        }
        LeaveTransaction debit = balanceService.encash(encashment.getEmployee(), encashment.getLeavePolicy(),
                encashment.getDays(), "Encashed " + days(encashment.getDays()) + " days (encashment request "
                        + encashment.getId() + ")", approver.getId());
        encashment.setLeaveTransaction(debit);
        return decide(encashment, EncashmentStatus.APPROVED, approver, note);
    }

    /** Rejects a pending request. The balance is not touched. Nobody rejects their own request. */
    @Transactional
    public LeaveEncashmentDto reject(UUID id, String note) {
        LeaveEncashment encashment = lockPending(id);
        Employee approver = decider(encashment, "reject this encashment request");
        return decide(encashment, EncashmentStatus.REJECTED, approver, note);
    }

    /** Withdraws a pending request, by the employee or by someone who may change their leave. */
    @Transactional
    public LeaveEncashmentDto cancel(UUID id, String note) {
        LeaveEncashment encashment = lockPending(id);
        if (!leaveAccess.allowsFor("edit", encashment.getEmployee().getId())) {
            throw new AccessDeniedException("You may not cancel this employee's encashment request");
        }
        Employee actor = currentEmployee.requireCurrentEmployee("cancel an encashment request");
        return decide(encashment, EncashmentStatus.CANCELLED, actor, note);
    }

    /** One request, for someone who may read the employee's leave. */
    @Transactional(readOnly = true)
    public LeaveEncashmentDto get(UUID id) {
        LeaveEncashment encashment = encashmentRepository.findByIdAndOrganizationId(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(id));
        if (!leaveAccess.allowsFor("read", encashment.getEmployee().getId())) {
            throw new AccessDeniedException("You may not read this employee's encashment requests");
        }
        return mapper.toEncashmentDto(encashment);
    }

    /** An employee's requests, newest first. */
    @Transactional(readOnly = true)
    public PageResponse<LeaveEncashmentDto> listForEmployee(Long employeeId, PageQuery page) {
        return PageResponse.of(encashmentRepository.findByEmployee(employeeId, TenantContext.getCurrentOrgId(),
                PageRequest.of(page.getPageNo(), page.getPageSize())), mapper::toEncashmentDto);
    }

    /** The organization's requests, optionally of one status, newest first: the approvers' queue. */
    @Transactional(readOnly = true)
    public PageResponse<LeaveEncashmentDto> listForOrganization(EncashmentStatus status, PageQuery page) {
        return PageResponse.of(encashmentRepository.findByOrganization(TenantContext.getCurrentOrgId(), status,
                PageRequest.of(page.getPageNo(), page.getPageSize())), mapper::toEncashmentDto);
    }

    private LeaveEncashment lockPending(UUID id) {
        LeaveEncashment encashment = encashmentRepository.lockByIdAndOrganizationId(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(id));
        if (encashment.getStatus() != EncashmentStatus.PENDING) {
            throw new InvalidRequestException("Encashment request " + id + " is "
                    + encashment.getStatus().name().toLowerCase() + ", not waiting for a decision");
        }
        return encashment;
    }

    private Employee decider(LeaveEncashment encashment, String action) {
        Employee approver = currentEmployee.requireCurrentEmployee(action);
        if (approver.getId().equals(encashment.getEmployee().getId())) {
            throw new AccessDeniedException("You cannot decide your own encashment request");
        }
        return approver;
    }

    private LeaveEncashmentDto decide(LeaveEncashment encashment, EncashmentStatus status, Employee actor, String note) {
        encashment.setStatus(status);
        encashment.setDecidedById(actor.getId());
        encashment.setDecidedAt(LocalDateTime.now(siteClock));
        encashment.setDecisionNote(note);
        return mapper.toEncashmentDto(encashmentRepository.save(encashment));
    }

    /** A day count as people write it: 36, not 36.0. */
    static String days(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static ResourceNotFoundException notFound(UUID id) {
        return new ResourceNotFoundException("Encashment request " + id + " was not found in this organization");
    }
}
