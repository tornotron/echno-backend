package org.tornotron.echno_backend.leave.dto;

import lombok.extern.jackson.Jacksonized;
import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.leave.enums.AccrualMethod;
import org.tornotron.echno_backend.leave.enums.LeaveApproverRole;
import org.tornotron.echno_backend.leave.enums.WeekendHolidayTreatment;

@Schema(description = "Payload to create a leave policy for an organization, with its quota, accrual and "
        + "eligibility rules.")
@Builder(toBuilder = true)
@Jacksonized
public record LeavePolicyCreationDto(
        @Schema(description = "Id of the organization the policy belongs to.", example = "2")
        @NotNull(message = "Organization ID is required")
        Long organizationId,

        @Schema(description = "Short code identifying the leave type.", example = "CL")
        @NotBlank(message = "Leave type code is required")
        @Size(max = 50, message = "Leave type code must not exceed 50 characters")
        String leaveTypeCode,

        @Schema(description = "Display name of the leave type.", example = "Casual Leave")
        @NotBlank(message = "Leave type name is required")
        @Size(max = 100, message = "Leave type name must not exceed 100 characters")
        String leaveTypeName,

        @Schema(description = "Description of the leave type and when it applies.", example = "Short-notice "
                + "leave for personal matters, not carried forward beyond the configured limit")
        @Size(max = 500, message = "Description must not exceed 500 characters")
        String description,

        @Schema(description = "Total days granted per year under this policy.", example = "12.0")
        @NotNull(message = "Annual quota is required")
        @Positive(message = "Annual quota must be positive")
        Double annualQuota,

        @Schema(description = "First month of the leave year, fixed at creation. Defaults to January. "
                + "Balances use the ending year, so December 2026 through November 2027 is 2027.", example = "12")
        @jakarta.validation.constraints.Min(1)
        @jakarta.validation.constraints.Max(12)
        Integer leaveYearStartMonth,

        @Schema(description = "Days accrued per completed month, for policies that accrue monthly instead of "
                + "granting the full quota upfront.", example = "1.0")
        Double accrualRatePerMonth,

        @Schema(description = "Maximum days that can be carried forward into the next year.", example = "5.0")
        Double carryForwardLimit,

        @Schema(description = "Number of months into the next year before carried-forward days expire.", example = "3")
        Integer carryForwardExpiryMonths,

        @Schema(description = "Smallest number of days that can be requested at once.", example = "0.5")
        Double minDaysPerRequest,

        @Schema(description = "Largest number of days that can be requested at once.", example = "15.0")
        Double maxDaysPerRequest,

        @Schema(description = "Minimum number of days' notice required before the leave starts.", example = "2")
        Integer advanceNoticeDays,

        @Schema(description = "Whether a supporting attachment is required for requests under this policy.", example = "false")
        Boolean requiresAttachment,

        @Schema(description = "Number of consecutive days after which an attachment becomes required, when "
                + "requiresAttachment is true.", example = "3")
        Integer attachmentRequiredAfterDays,

        @Schema(description = "What the supporting document should be, shown to the requester when one is "
                + "required.", example = "Hospital discharge summary or birth certificate")
        @Size(max = 500, message = "Supporting document note must not exceed 500 characters")
        String supportingDocumentNote,

        @Schema(description = "How the annual quota reaches the balance. Defaults to MONTHLY.", example = "MONTHLY")
        AccrualMethod accrualMethod,

        @Schema(description = "How weekends and declared holidays inside a request are charged. Defaults to "
                + "CHARGE_ALL_DAYS, the end-to-end calendar count.", example = "CHARGE_ALL_DAYS")
        WeekendHolidayTreatment weekendHolidayTreatment,

        @Schema(description = "Which tier approves requests under this policy. Defaults to REPORTING_MANAGER, "
                + "the management line.", example = "REPORTING_MANAGER")
        LeaveApproverRole approverRole,

        @Schema(description = "Genders this policy applies to.", example = "ALL")
        String applicableGenders,

        @Schema(description = "Minimum months of service before an employee becomes eligible.", example = "6")
        Integer minServiceMonths,

        @Schema(description = "Whether requests under this policy can be for half a day.", example = "true")
        Boolean allowHalfDay,

        @Schema(description = "Whether leave taken under this policy is paid.", example = "true")
        Boolean isPaid,

        @Schema(description = "Order this policy is shown in, relative to the organization's other policies.", example = "1")
        Integer displayOrder
) {
    /** Values a field takes when the payload leaves it out. An explicit null stays null. */
    public static class LeavePolicyCreationDtoBuilder {
        private Double minDaysPerRequest = 0.5;
        private Integer advanceNoticeDays = 0;
        private Boolean requiresAttachment = false;
        private AccrualMethod accrualMethod = AccrualMethod.MONTHLY;
        private WeekendHolidayTreatment weekendHolidayTreatment = WeekendHolidayTreatment.CHARGE_ALL_DAYS;
        private LeaveApproverRole approverRole = LeaveApproverRole.REPORTING_MANAGER;
        private String applicableGenders = "ALL";
        private Integer minServiceMonths = 0;
        private Boolean allowHalfDay = true;
        private Boolean isPaid = true;
        private Integer displayOrder = 0;
    }
}
