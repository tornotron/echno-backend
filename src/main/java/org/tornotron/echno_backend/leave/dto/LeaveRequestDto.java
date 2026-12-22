package org.tornotron.echno_backend.leave.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.leave.enums.HalfDayType;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.enums.WeekendHolidayTreatment;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A leave request with its dates, current approval state and approval trail.")
@Builder(toBuilder = true)
public record LeaveRequestDto(
        @Schema(description = "Id of the leave request.", example = "241")
        Long id,

        @Schema(description = "Human-readable request number.", example = "LR-2026-0241")
        String requestNumber,

        @Schema(description = "Id of the employee who raised the request.", example = "18")
        Long employeeId,

        @Schema(description = "Name of the employee who raised the request.", example = "Ravi Kumar")
        String employeeName,

        @Schema(nullable = true, description = "Department of the employee who raised the request. Read from "
                + "the employee record, which the employee table permits to carry no department.", example = "Civil")
        String department,

        @Schema(description = "Id of the organization the employee belongs to.", example = "2")
        Long organizationId,

        @Schema(description = "Leave policy the request is raised under.")
        LeavePolicySimpleDto leavePolicy,

        @Schema(description = "First day of leave.", example = "2026-09-14")
        LocalDate startDate,

        @Schema(nullable = true, description = "Whether the start date is a full day or a half day. Null where "
                + "the requester did not mark the first day as a half day; the column is written only when they "
                + "did.", example = "FULL_DAY")
        HalfDayType startHalfDayType,

        @Schema(description = "Last day of leave.", example = "2026-09-16")
        LocalDate endDate,

        @Schema(nullable = true, description = "Whether the end date is a full day or a half day. Null where "
                + "the requester did not mark the last day as a half day; the column is written only when they "
                + "did.", example = "SECOND_HALF")
        HalfDayType endHalfDayType,

        @Schema(nullable = true, description = "The weekend and holiday treatment that produced totalDays: "
                + "CHARGE_ALL_DAYS, EXCLUDE_NON_WORKING_DAYS or SANDWICH. Null on requests charged before "
                + "the treatment existed, which were counted end to end.", example = "SANDWICH")
        WeekendHolidayTreatment deductionRule,

        @Schema(description = "Days charged to the balance, after the half-day markers and the policy's "
                + "weekend and holiday treatment.", example = "2.5")
        Double totalDays,

        @Schema(description = "Reason for the leave.", example = "Attending sister's wedding in Coimbatore")
        String reason,

        @Schema(description = "Current status of the request.", example = "PENDING_APPROVAL")
        LeaveStatus status,

        @Schema(nullable = true, description = "Id of the employee who must act next in the approval chain. "
                + "Never set on a draft, and cleared once the request reaches a final state (approved, rejected, "
                + "cancelled or withdrawn).", example = "5")
        Long currentApproverId,

        @Schema(nullable = true, description = "Name of the employee who must act next in the approval chain. "
                + "Null whenever currentApproverId is, since it is read from that employee.", example = "Anitha Menon")
        String currentApproverName,

        @Schema(nullable = true, description = "The approval level currently pending action. Set when the "
                + "approval chain is built at submission, so it is null on a draft and on a request that was "
                + "finalized immediately because no approver could be resolved for the employee.", example = "1")
        Integer currentApprovalLevel,

        @Schema(nullable = true, description = "The highest approval level configured for this request. "
                + "Written alongside currentApprovalLevel when the request is routed, and null wherever that "
                + "one is. A request has one approver, so this is 1; only a request raised before single "
                + "approval reads higher.", example = "1")
        Integer maxApprovalLevel,

        @Schema(nullable = true, description = "Contact number or address reachable during the leave. Null "
                + "where the requester supplied none.", example = "9847012345")
        String contactDuringLeave,

        @Schema(nullable = true, description = "Id of the employee handling handover during the leave. Null "
                + "where no handover was arranged.", example = "12")
        Long handoverToId,

        @Schema(nullable = true, description = "Name of the employee handling handover during the leave. "
                + "Filled in only by the single-request read; every list response, and every response returned "
                + "by a create, update or approval action, leaves it null even when handoverToId is set.",
                example = "Deepak Nair")
        String handoverToName,

        @Schema(nullable = true, description = "Notes for the person receiving the handover. Null where none "
                + "were written.", example = "Site inspection at "
                + "Riverside Towers is due on 2026-09-15, please coordinate with the QA team")
        String handoverNotes,

        @Schema(nullable = true, description = "Time the request was cancelled. Null until the request is "
                + "cancelled.", example = "2026-09-10T11:20:00")
        LocalDateTime cancelledAt,

        @Schema(nullable = true, description = "Reason the request was cancelled. Null until the request is "
                + "cancelled, and on a cancellation recorded without a reason.",
                example = "Wedding postponed to next month")
        String cancellationReason,

        @Schema(description = "Time the request was created.", example = "2026-08-30T09:15:00")
        LocalDateTime createdAt,

        @Schema(description = "Time the request was last updated.", example = "2026-09-01T14:05:00")
        LocalDateTime updatedAt,

        @Schema(description = "Approval actions recorded against this request, in the order they occurred.")
        List<LeaveApprovalDto> approvals,

        @Schema(description = "Whether this leave's policy asks for a supporting document over these dates, so it "
                + "cannot be submitted until one is attached to the draft. True when the policy requires an "
                + "attachment and either sets no day threshold or the leave runs longer than the threshold in "
                + "calendar days.", example = "true")
        boolean attachmentRequired,

        @Schema(nullable = true, description = "How many supporting documents are attached. Returned by the single "
                + "request read; null on list reads, which do not count them.", example = "1")
        Integer attachmentCount
) {
}
