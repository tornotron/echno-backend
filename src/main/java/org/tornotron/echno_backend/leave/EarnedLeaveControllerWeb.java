package org.tornotron.echno_backend.leave;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveAccrualDto;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveAccrualRunDto;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveSettingsDto;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveSettingsUpdateDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentCreationDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentDecisionDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentDto;
import org.tornotron.echno_backend.leave.enums.EncashmentStatus;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/earned-leave/web")
@Validated
@Tag(
        name = "Earned Leave (Web)",
        description = "The organization's Earned Leave rules, the monthly accrual by days worked, and encashment "
                + "requests. Settings are read by anyone who reads leave and kept by whoever maintains leave "
                + "policies. An employee asks to encash their own Earned Leave; whoever may adjust leave balances "
                + "(the system admin and HR admin) approves or rejects, and approval takes the days off the "
                + "balance. The payment itself happens outside Echno."
)
public class EarnedLeaveControllerWeb {

    private final EarnedLeaveSettingsService settingsService;
    private final EarnedLeaveAccrualService accrualService;
    private final LeaveEncashmentService encashmentService;

    public EarnedLeaveControllerWeb(EarnedLeaveSettingsService settingsService,
                                    EarnedLeaveAccrualService accrualService,
                                    LeaveEncashmentService encashmentService) {
        this.settingsService = settingsService;
        this.accrualService = accrualService;
        this.encashmentService = encashmentService;
    }

    @GetMapping("/settings")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(summary = "Get the Earned Leave rules",
            description = "Returns the organization's Earned Leave policy, accrual rate and encashment rules.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Settings returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read leave")
    })
    public ResponseEntity<EarnedLeaveSettingsDto> getSettings() {
        return ResponseEntity.ok(settingsService.getSettings());
    }

    @PutMapping("/settings")
    @PreAuthorize("@access.can('leave-policies', 'maintain')")
    @Operation(summary = "Save the Earned Leave rules",
            description = "Saves the organization's Earned Leave rules whole. Turning accrual by days worked on "
                    + "starts it with the current month; turning it off returns the policy to its own accrual "
                    + "from the current month.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Settings saved"),
            @ApiResponse(responseCode = "400", description = "The settings failed validation"),
            @ApiResponse(responseCode = "403", description = "Caller may not maintain leave policies"),
            @ApiResponse(responseCode = "404", description = "No leave policy with the given id")
    })
    public ResponseEntity<EarnedLeaveSettingsDto> updateSettings(@Valid @RequestBody EarnedLeaveSettingsUpdateDto dto) {
        return ResponseEntity.ok(settingsService.updateSettings(dto));
    }

    @GetMapping("/accruals")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.allowsFor('read', #employeeId)")
    @Operation(summary = "List an employee's Earned Leave accrual months",
            description = "Returns the months accrued by days worked, newest first, each with the days worked, "
                    + "the rate and the days credited.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of accrual months returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read this employee's leave"),
            @ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<PageResponse<EarnedLeaveAccrualDto>> listAccruals(
            @RequestParam Long employeeId, @Valid @ParameterObject PageQuery page) {
        return ResponseEntity.ok(accrualService.listForEmployee(employeeId, page));
    }

    @PostMapping("/accruals/run")
    @PreAuthorize("@access.can('leave', 'adjust-balances')")
    @Operation(summary = "Post the Earned Leave accrual now",
            description = "Posts every closed month not yet accrued for the organization's employees, as the "
                    + "daily job does. Months already posted are left alone, so running it again credits nothing.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Accrual posted"),
            @ApiResponse(responseCode = "403", description = "Caller may not adjust leave balances")
    })
    public ResponseEntity<EarnedLeaveAccrualRunDto> runAccrual() {
        return ResponseEntity.ok(new EarnedLeaveAccrualRunDto(accrualService.accrueOrganization(accrualService.today())));
    }

    @PostMapping("/encashments")
    @PreAuthorize("@access.can('leave', 'create') and @leaveAccess.allowsFor('create', #dto.employeeId)")
    @Operation(summary = "Ask to encash Earned Leave",
            description = "Records a request to be paid for Earned Leave days. Allowed once the balance has reached "
                    + "the organization's threshold, within the per-request cap and the days the employee can draw "
                    + "on, with no other request pending.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Request recorded"),
            @ApiResponse(responseCode = "400", description = "Encashment is off, the balance is below the threshold, "
                    + "or the days are not allowed"),
            @ApiResponse(responseCode = "403", description = "Caller may not raise leave for this employee"),
            @ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<LeaveEncashmentDto> requestEncashment(@Valid @RequestBody LeaveEncashmentCreationDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(encashmentService.request(dto));
    }

    @GetMapping("/encashments")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.allowsFor('read', #employeeId)")
    @Operation(summary = "List an employee's encashment requests", description = "Newest first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read this employee's leave")
    })
    public ResponseEntity<PageResponse<LeaveEncashmentDto>> listEmployeeEncashments(
            @RequestParam Long employeeId, @Valid @ParameterObject PageQuery page) {
        return ResponseEntity.ok(encashmentService.listForEmployee(employeeId, page));
    }

    @GetMapping("/encashments/queue")
    @PreAuthorize("@access.can('leave', 'read') and @leaveAccess.acrossOrganization('read')")
    @Operation(summary = "List the organization's encashment requests",
            description = "Every employee's requests, newest first, optionally of one status. The approvers' queue.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read every employee's leave")
    })
    public ResponseEntity<PageResponse<LeaveEncashmentDto>> listEncashmentQueue(
            @Schema(description = "Only requests in this status. Omit for all.", nullable = true)
            @RequestParam(required = false) EncashmentStatus status,
            @Valid @ParameterObject PageQuery page) {
        return ResponseEntity.ok(encashmentService.listForOrganization(status, page));
    }

    @GetMapping("/encashments/{id}")
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(summary = "Get an encashment request",
            description = "Returns one request, to the employee and to anyone who may read their leave.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read this employee's leave"),
            @ApiResponse(responseCode = "404", description = "No encashment request with the given id")
    })
    public ResponseEntity<LeaveEncashmentDto> getEncashment(@PathVariable UUID id) {
        return ResponseEntity.ok(encashmentService.get(id));
    }

    @PostMapping("/encashments/{id}/approve")
    @PreAuthorize("@access.can('leave', 'adjust-balances')")
    @Operation(summary = "Approve an encashment request",
            description = "Takes the days off the employee's Earned Leave balance as one ENCASHMENT ledger row. "
                    + "Nothing is posted to payroll or the journal. Nobody approves their own request.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request approved"),
            @ApiResponse(responseCode = "400", description = "The request is not pending or the balance cannot cover it"),
            @ApiResponse(responseCode = "403", description = "Caller may not adjust leave balances, or it is their own request"),
            @ApiResponse(responseCode = "404", description = "No encashment request with the given id")
    })
    public ResponseEntity<LeaveEncashmentDto> approveEncashment(
            @PathVariable UUID id, @Valid @RequestBody(required = false) LeaveEncashmentDecisionDto dto) {
        return ResponseEntity.ok(encashmentService.approve(id, dto == null ? null : dto.note()));
    }

    @PostMapping("/encashments/{id}/reject")
    @PreAuthorize("@access.can('leave', 'adjust-balances')")
    @Operation(summary = "Reject an encashment request", description = "The balance is not touched.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request rejected"),
            @ApiResponse(responseCode = "400", description = "The request is not pending"),
            @ApiResponse(responseCode = "403", description = "Caller may not adjust leave balances, or it is their own request"),
            @ApiResponse(responseCode = "404", description = "No encashment request with the given id")
    })
    public ResponseEntity<LeaveEncashmentDto> rejectEncashment(
            @PathVariable UUID id, @Valid @RequestBody(required = false) LeaveEncashmentDecisionDto dto) {
        return ResponseEntity.ok(encashmentService.reject(id, dto == null ? null : dto.note()));
    }

    @PostMapping("/encashments/{id}/cancel")
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(summary = "Cancel an encashment request",
            description = "Withdraws a pending request, by the employee or by someone who may change their leave.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Request cancelled"),
            @ApiResponse(responseCode = "400", description = "The request is not pending"),
            @ApiResponse(responseCode = "403", description = "Caller may not change this employee's leave"),
            @ApiResponse(responseCode = "404", description = "No encashment request with the given id")
    })
    public ResponseEntity<LeaveEncashmentDto> cancelEncashment(
            @PathVariable UUID id, @Valid @RequestBody(required = false) LeaveEncashmentDecisionDto dto) {
        return ResponseEntity.ok(encashmentService.cancel(id, dto == null ? null : dto.note()));
    }
}
