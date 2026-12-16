package org.tornotron.echno_backend.leave.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "An employee's leave balance under one policy for one year.")
@Data
public class LeaveBalanceDto {
    @Schema(description = "Id of the balance record.", example = "88")
    private Long id;

    @Schema(description = "Id of the employee this balance belongs to.", example = "18")
    private Long employeeId;

    @Schema(description = "Name of the employee this balance belongs to.", example = "Ravi Kumar")
    private String employeeName;

    @Schema(description = "Leave policy this balance is tracked under.")
    private LeavePolicySimpleDto leavePolicy;

    @Schema(description = "Ending year of this policy’s leave cycle.", example = "2026")
    private Integer year;

    @Schema(description = "Balance carried into the year before any accrual.", example = "2.0")
    private Double openingBalance;

    @Schema(description = "Days accrued so far this year.", example = "9.0")
    private Double accrued;

    @Schema(description = "Days already used this year.", example = "3.5")
    private Double used;

    @Schema(description = "Days locked in pending, not-yet-approved requests.", example = "1.0")
    private Double pending;

    @Schema(description = "Days available, after used and pending are deducted.", example = "6.5")
    private Double available;

    @Schema(description = "Days that can still be booked, respecting per-request limits.", example = "6.5")
    private Double bookable;

    @Schema(nullable = true, description = "Days carried forward from the previous year. Written as zero on "
            + "every balance the application creates, but the column permits null, so a row loaded outside the "
            + "application can carry none.", example = "1.5")
    private Double carryForwardFromPrevious;

    @Schema(nullable = true, description = "Date the carried-forward days expire. Null where the policy sets "
            + "no carry-forward expiry, and where nothing was carried forward.", example = "2026-03-31")
    private LocalDate carryForwardExpiryDate;

    @Schema(nullable = true, description = "Time this balance was last recalculated. Null until the accrual "
            + "service first runs against the balance, and on the transient zero balance returned for a year "
            + "before the employee joined.", example = "2026-08-20T02:00:00")
    private LocalDateTime lastCalculatedAt;
}
