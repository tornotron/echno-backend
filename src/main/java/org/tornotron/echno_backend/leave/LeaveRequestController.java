package org.tornotron.echno_backend.leave;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.leave.dto.LeaveCancellationDto;
import org.tornotron.echno_backend.leave.dto.LeaveDaysCalculationDto;
import org.tornotron.echno_backend.leave.dto.LeaveDaysCalculationResultDto;
import org.tornotron.echno_backend.leave.dto.LeaveRequestCreationDto;
import org.tornotron.echno_backend.leave.dto.LeaveRequestDto;
import org.tornotron.echno_backend.leave.dto.LeaveRequestUpdateFieldsDto;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springdoc.core.annotations.ParameterObject;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQuery20;

@RestController
@RequestMapping("/api/v1/leave-requests")
@Validated
@Tag(
        name = "Leave Requests",
        description = "The leave request lifecycle: draft creation, submission for approval, cancellation "
                + "and withdrawal, plus reads by request id, employee, status, organization or approver, "
                + "conflict checking and total-days calculation. Reads and updates on another employee's "
                + "requests are gated to the system-admin or hr-admin role; actions on a caller's own "
                + "request are gated to the caller being that employee."
)
public class LeaveRequestController {

    private final LeaveRequestService requestService;

    public LeaveRequestController(LeaveRequestService requestService) {
        this.requestService = requestService;
    }

    @PostMapping
    @PreAuthorize("@access.can('leave', 'create') and @leaveAccess.allowsFor('create', #employeeId)")
    @Operation(
            summary = "Create a leave request",
            description = "Creates a leave request for the given employee from the dates, policy and reason "
                    + "in the payload. Submitted immediately for approval when submitImmediately is true, "
                    + "otherwise saved as a draft."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Request created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The request payload failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The requested dates overlap an existing leave request, or the balance is insufficient")
    })
    public ResponseEntity<LeaveRequestDto> createRequest(
            @RequestParam Long employeeId,
            @Valid @RequestBody LeaveRequestCreationDto dto) {
        LeaveRequestDto created = requestService.createRequest(dto,employeeId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/request-id/{requestId}")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "Get a leave request by id",
            description = "Returns a single leave request with its approval trail. Readable by the "
                    + "employee the leave belongs to, everybody named in its approval chain, and the "
                    + "system-admin or hr-admin roles. This is the read the request detail screen is "
                    + "built on, and the approve, reject and delegate actions live on that screen, so "
                    + "an approver has to be able to make it."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Request found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave, or takes no part in this request and holds neither leave-administrator role"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<LeaveRequestDto> getRequest(@PathVariable Long requestId) {
        return ResponseEntity.ok(requestService.getRequest(requestId));
    }

    @GetMapping("/employee-id/{employeeId}")
    @PreAuthorize("@access.can('leave', 'read') and @orgSecurity.isSelfInCurrentTenant(#employeeId)")
    @Operation(
            summary = "List an employee's leave requests",
            description = "Returns a page of leave requests raised by the employee, across all statuses, "
                    + "newest first."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of requests returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<PageResponse<LeaveRequestDto>> getEmployeeRequests(
            @PathVariable Long employeeId,
            @Valid @ParameterObject PageQuery20 pageQuery) {
        return ResponseEntity.ok(PageResponse.of(requestService.getRequestsByEmployee(
                employeeId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/employee-id/{employeeId}/status/{status}")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.acrossOrganization('read')")
    @Operation(
            summary = "List an employee's leave requests by status",
            description = "Returns the employee's leave requests filtered to the given status, for "
                    + "example PENDING_APPROVAL or APPROVED, one page at a time, newest first."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Requests returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<PageResponse<LeaveRequestDto>> getEmployeeRequestsByStatus(
            @PathVariable Long employeeId,
            @PathVariable LeaveStatus status,
            @Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(PageResponse.of(requestService.getRequestsByEmployeeAndStatus(
                employeeId, status, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/organization-id/{organizationId}")
    @PreAuthorize("@orgSecurity.isCurrentTenant(#organizationId) "
            + "and @access.can('leave', 'read') and @leaveAccess.acrossOrganization('read')")
    @Operation(
            summary = "List an organization's leave requests",
            description = "Returns a page of the leave requests raised within the given organization, newest "
                    + "first. The organization has to "
                    + "be the caller's own. Identical to the /web twin beside it, which takes the "
                    + "organization from the session instead."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Requests returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Unknown status, or 'from' is after 'to'"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave, or lacks the required role in it")
    })
    // organizationId is bound for the guard rather than for the service. The published path
    // promises the id decides what is returned, and nothing read it: the handler answered the
    // caller's own tenant whatever was in the segment, so a caller who named another organization
    // was handed their own requests as though the id had been honoured. Binding it makes the
    // segment mean what the contract says by refusing anything but the tenant in force, after
    // which the service's TenantContext read is the same organization. Whether the route should
    // keep the segment at all is a contract decision; no client calls this route today, both
    // reach the /web twin. See issue #700.
    public ResponseEntity<PageResponse<LeaveRequestDto>> getOrganizationRequests(
            @PathVariable Long organizationId, @Valid @ParameterObject PageQuery pageQuery,
            @Parameter(description = "Only requests in this status")
            @RequestParam(required = false) LeaveStatus status,
            @Parameter(description = "Only requests ending on or after this date (yyyy-MM-dd)")
            @RequestParam(required = false) LocalDate from,
            @Parameter(description = "Only requests starting on or before this date (yyyy-MM-dd)")
            @RequestParam(required = false) LocalDate to) {
        return ResponseEntity.ok(PageResponse.of(requestService.getRequestsByOrganization(
                pageQuery.getPageNo(), pageQuery.getPageSize(), status, from, to)));
    }

    @GetMapping("/pending-approvals")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "List the requests waiting on you",
            description = "Returns the leave requests currently awaiting a decision from the signed-in "
                    + "caller. The approver used to be a query parameter under a guard that only asked "
                    + "for a role, so an administrator could read a colleague's queue while the managers "
                    + "an approval chain is actually built from could not read their own; a caller that "
                    + "still sends approverId is served their own queue, because a query parameter no "
                    + "handler declares is ignored. One page at a time, newest first."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Pending requests returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave, or has no employee record in it, so there is no queue to serve")
    })
    public ResponseEntity<PageResponse<LeaveRequestDto>> getPendingApprovals(@Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.ok(PageResponse.of(requestService.getPendingApprovals(pageQuery.getPageNo(), pageQuery.getPageSize())));
    }

    @GetMapping("/pending-approvals/count")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "Count the requests waiting on you",
            description = "Returns the number of leave requests currently awaiting a decision from the "
                    + "signed-in caller, for the badge a client draws on the menu."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Count returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave, or has no employee record in it, so there is no queue to count")
    })
    public ResponseEntity<Map<String, Long>> getPendingApprovalCount() {
        long count = requestService.getPendingApprovalCount();
        return ResponseEntity.ok(Map.of("count", count));
    }

    @PatchMapping("request-id/{requestId}")
    // Ownership is settled in LeaveRequestService against the request's own employee: this
    // handler takes no employee id, so there is nothing here for a self-check to read.
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(
            summary = "Partially update a leave request",
            description = "Applies the given field updates to a draft leave request and returns the "
                    + "updated record."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Request updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "One of the update fields failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The updated dates overlap an existing leave request, or the request is no longer editable")
    })
    public ResponseEntity<LeaveRequestDto> updateRequest(
            @PathVariable Long requestId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(schema = @Schema(implementation = LeaveRequestUpdateFieldsDto.class)))
            @RequestBody Map<String, Object> updates) {
        return ResponseEntity.ok(requestService.updateRequest(requestId, updates));
    }

    @PostMapping("/request-id/{requestId}/submit")
    // Ownership is settled in LeaveRequestService against the request's own employee: this
    // handler takes no employee id, so there is nothing here for a self-check to read.
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(
            summary = "Submit a leave request for approval",
            description = "Moves a draft leave request into the approval workflow, assigning the first "
                    + "approver in the chain."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Request submitted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The policy requires a supporting document for this leave and none is attached"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The request is not in a submittable state, or the balance is insufficient")
    })
    public ResponseEntity<LeaveRequestDto> submitRequest(@PathVariable Long requestId) {
        return ResponseEntity.ok(requestService.submitRequest(requestId));
    }

    @PostMapping("/request-id/{requestId}/cancel")
    // Ownership is settled in LeaveRequestService against the request's own employee: this
    // handler takes no employee id, so there is nothing here for a self-check to read.
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(
            summary = "Cancel a leave request",
            description = "Cancels an already-approved leave request and records the given reason, "
                    + "reversing any balance already deducted."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Request cancelled"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The request is not in a cancellable state")
    })
    public ResponseEntity<LeaveRequestDto> cancelRequest(
            @PathVariable Long requestId,
            @Valid @RequestBody LeaveCancellationDto dto) {
        return ResponseEntity.ok(requestService.cancelRequest(requestId, dto.reason()));
    }

    @PostMapping("/request-id/{requestId}/withdraw")
    // Ownership is settled in LeaveRequestService against the request's own employee: this
    // handler takes no employee id, so there is nothing here for a self-check to read.
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(
            summary = "Withdraw a leave request",
            description = "Withdraws a leave request that is still pending approval, before any approver "
                    + "has acted on it."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Request withdrawn"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The request is not in a withdrawable state")
    })
    public ResponseEntity<LeaveRequestDto> withdrawRequest(@PathVariable Long requestId) {
        return ResponseEntity.ok(requestService.withdrawRequest(requestId));
    }

    @GetMapping("/conflicts")
    @PreAuthorize("@access.can('leave', 'read') and @orgSecurity.isSelfInCurrentTenant(#employeeId)")
    @Operation(
            summary = "Get conflicting leave dates",
            description = "Returns the dates within the given range that already fall inside another leave "
                    + "request for the employee."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Conflicting dates returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<List<LocalDate>> getConflictingDates(
            @RequestParam Long employeeId,
            @RequestParam LocalDate startDate,
            @RequestParam LocalDate endDate) {
        return ResponseEntity.ok(requestService.getConflictingDates(employeeId, startDate, endDate));
    }

    @PostMapping("/calculate-days")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "Calculate total leave days",
            description = "Calculates what a leave request between startDate and endDate would cost, "
                    + "accounting for the optional half-day type at either end and, when leavePolicyId "
                    + "is given, the policy's weekend and holiday treatment."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Total days calculated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "startDate or endDate is missing or not a valid date"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read leave")
    })
    public ResponseEntity<LeaveDaysCalculationResultDto> calculateDays(
            @Valid @RequestBody LeaveDaysCalculationDto dto) {
        LeaveCharge charge = requestService.charge(
                dto.leavePolicyId(),
                dto.startDate(),
                dto.startHalfDayType(),
                dto.endDate(),
                dto.endHalfDayType());

        return ResponseEntity.ok(new LeaveDaysCalculationResultDto(
                charge.chargedDays(),
                charge.calendarDays(),
                charge.nonWorkingDaysExcluded(),
                charge.rule()));
    }
}
