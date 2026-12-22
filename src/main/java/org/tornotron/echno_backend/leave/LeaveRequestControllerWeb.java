package org.tornotron.echno_backend.leave;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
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

@RestController
@RequestMapping("/api/v1/leave-requests/web")
@Validated
@Tag(
        name = "Leave Requests (Web)",
        description = "Web-console equivalent of the leave request endpoints, addressing the request and "
                + "employee by query parameters instead of path segments, plus a lookup of requests by "
                + "approver. Covers creation, submission, cancellation, withdrawal, reads and conflict and "
                + "total-days calculation. Reads and updates on another employee's requests are gated to "
                + "the system-admin or hr-admin role; actions on a caller's own request are gated to the "
                + "caller being that employee."
)
public class LeaveRequestControllerWeb {

    private final LeaveRequestService requestService;


    public LeaveRequestControllerWeb(LeaveRequestService requestService) {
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
            @ApiResponse(responseCode = "201", description = "Request created"),
            @ApiResponse(responseCode = "400", description = "The request payload failed validation"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @ApiResponse(responseCode = "409", description = "The requested dates overlap an existing leave request, or the balance is insufficient")
    })
    public ResponseEntity<LeaveRequestDto> createRequest(
            @RequestParam Long employeeId,
            @Valid @RequestBody LeaveRequestCreationDto dto) {
        LeaveRequestDto created = requestService.createRequest(dto,employeeId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/request")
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
            @ApiResponse(responseCode = "200", description = "Request found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave, or takes no part in this request and holds neither leave-administrator role"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<LeaveRequestDto> getRequest(@RequestParam Long requestId) {
        return ResponseEntity.ok(requestService.getRequest(requestId));
    }

    @GetMapping("/employee")
    @PreAuthorize("@access.can('leave', 'read') and @orgSecurity.isSelfInCurrentTenant(#employeeId)")
    @Operation(
            summary = "List an employee's leave requests",
            description = "Returns the leave requests raised by the employee, across all statuses, as a "
                    + "flat list."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<List<LeaveRequestDto>> getEmployeeRequests(
            @RequestParam Long employeeId,
            Pageable pageable) {
        return ResponseEntity.ok(requestService.getRequestsByEmployee(employeeId, pageable).getContent());
    }

    @GetMapping("/employee-by-status")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.acrossOrganization('read')")
    @Operation(
            summary = "List an employee's leave requests by status",
            description = "Returns the employee's leave requests filtered to the given status, for "
                    + "example PENDING_APPROVAL or APPROVED."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<List<LeaveRequestDto>> getEmployeeRequestsByStatus(
            @RequestParam Long employeeId,
            @RequestParam LeaveStatus status) {
        return ResponseEntity.ok(requestService.getRequestsByEmployeeAndStatus(employeeId, status));
    }

    @GetMapping("/organization")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.acrossOrganization('read')")
    @Operation(
            summary = "List the current tenant's leave requests",
            description = "Returns every leave request raised within the caller's current tenant, "
                    + "optionally narrowed to one status and to the requests that overlap a date "
                    + "window. 'from' keeps requests ending on or after it; 'to' keeps requests "
                    + "starting on or before it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Requests returned"),
            @ApiResponse(responseCode = "400", description = "Unknown status, or 'from' is after 'to'"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave")
    })
    public ResponseEntity<List<LeaveRequestDto>> getOrganizationRequests(
            @RequestParam(required = false) LeaveStatus status,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return ResponseEntity.ok(requestService.getRequestsByOrganization(status, from, to));
    }

    @GetMapping("/approver")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "List the requests you have been an approver on",
            description = "Returns the leave requests, across all statuses, that name the signed-in caller "
                    + "as an approver at any level of the approval chain. This is an approver's own record "
                    + "of what they have handled. A caller that still sends approverId is served their own "
                    + "list, because a query parameter no handler declares is ignored."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave, or has no employee record in it")
    })
    public ResponseEntity<List<LeaveRequestDto>> getRequestsByApprover() {
        return ResponseEntity.ok(requestService.getRequestsByApprover());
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
                    + "handler declares is ignored."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Pending requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave, or has no employee record in it, so there is no queue to serve")
    })
    public ResponseEntity<List<LeaveRequestDto>> getPendingApprovals() {
        return ResponseEntity.ok(requestService.getPendingApprovals());
    }

    @GetMapping("/pending-approvals/count")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(
            summary = "Count the requests waiting on you",
            description = "Returns the number of leave requests currently awaiting a decision from the "
                    + "signed-in caller, for the badge a client draws on the menu."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Count returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave, or has no employee record in it, so there is no queue to count")
    })
    public ResponseEntity<Map<String, Long>> getPendingApprovalCount() {
        long count = requestService.getPendingApprovalCount();
        return ResponseEntity.ok(Map.of("count", count));
    }

    @PatchMapping("/update")
    @PreAuthorize("@access.can('leave', 'edit') and @leaveAccess.allowsFor('edit', #employeeId)")
    @Operation(
            summary = "Partially update a leave request",
            description = "Applies the given field updates to a draft leave request and returns the "
                    + "updated record."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request updated"),
            @ApiResponse(responseCode = "400", description = "One of the update fields failed validation"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @ApiResponse(responseCode = "409", description = "The updated dates overlap an existing leave request, or the request is no longer editable")
    })
    public ResponseEntity<LeaveRequestDto> updateRequest(
            @RequestParam Long requestId,
            @RequestParam Long employeeId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(schema = @Schema(implementation = LeaveRequestUpdateFieldsDto.class)))
            @RequestBody Map<String, Object> updates) {
        return ResponseEntity.ok(requestService.updateRequest(requestId, updates));
    }

    @PostMapping({"employee-id/{employeeId}/submit", "employeeId/{employeeId}/submit"})
    @PreAuthorize("@access.can('leave', 'edit') and @leaveAccess.allowsFor('edit', #employeeId)")
    @Operation(
            summary = "Submit a leave request for approval",
            description = "Moves a draft leave request into the approval workflow, assigning the first "
                    + "approver in the chain."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request submitted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The policy requires a supporting document for this leave and none is attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @ApiResponse(responseCode = "409", description = "The request is not in a submittable state, or the balance is insufficient")
    })
    public ResponseEntity<LeaveRequestDto> submitRequest(@RequestParam Long requestId,@PathVariable Long employeeId) {
        return ResponseEntity.ok(requestService.submitRequest(requestId));
    }

    @PostMapping("/cancel")
    @PreAuthorize("@access.can('leave', 'edit') and @leaveAccess.allowsFor('edit', #employeeId)")
    @Operation(
            summary = "Cancel a leave request",
            description = "Cancels an already-approved leave request and records the given reason, "
                    + "reversing any balance already deducted."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request cancelled"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @ApiResponse(responseCode = "409", description = "The request is not in a cancellable state")
    })
    public ResponseEntity<LeaveRequestDto> cancelRequest(
            @RequestParam Long requestId,
            @RequestParam Long employeeId,
            @Valid @RequestBody LeaveCancellationDto dto) {
        return ResponseEntity.ok(requestService.cancelRequest(requestId, dto.reason()));
    }

    @PostMapping({"employee-id/{employeeId}/withdraw", "employeeId/{employeeId}/withdraw"})
    @PreAuthorize("@access.can('leave', 'edit') and @leaveAccess.allowsFor('edit', #employeeId)")
    @Operation(
            summary = "Withdraw a leave request",
            description = "Withdraws a leave request that is still pending approval, before any approver "
                    + "has acted on it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request withdrawn"),
            @ApiResponse(responseCode = "403", description = "Caller may not make this change to leave"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id"),
            @ApiResponse(responseCode = "409", description = "The request is not in a withdrawable state")
    })
    public ResponseEntity<LeaveRequestDto> withdrawRequest(@RequestParam Long requestId,@PathVariable Long employeeId) {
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
            @ApiResponse(responseCode = "200", description = "Conflicting dates returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave"),
            @ApiResponse(responseCode = "404", description = "No employee with the given id")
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
            @ApiResponse(responseCode = "200", description = "Total days calculated"),
            @ApiResponse(responseCode = "400", description = "startDate or endDate is missing or not a valid date"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave")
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
