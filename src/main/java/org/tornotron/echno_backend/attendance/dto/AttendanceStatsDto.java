package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * Figures for a project's attendance on a day, counted in the database over the same filters as
 * the project listing (#1273), so they hold however many records the day has and whatever page a
 * client is on.
 *
 * <p>The rules behind the derived figures are the backend's, so every client shows the same
 * numbers:
 * <ul>
 *   <li>Present counts PRESENT and OVERTIME.</li>
 *   <li>The attendance rate is (present + late + half of the half days) over the total.</li>
 *   <li>The average work hours are taken over every matching record, so a record with no hours
 *       (an absence, say) counts as zero.</li>
 * </ul>
 */
@Schema(description = "Figures for a project's attendance on a day, over the listing's filters.")
public record AttendanceStatsDto(
        @Schema(description = "Every attendance record matching the filters, whatever its status.")
        long total,
        @Schema(description = "Count per attendance status, keyed by the status name (PRESENT, ABSENT, ...). "
                + "Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Status PRESENT or OVERTIME.")
        long present,
        @Schema(description = "Records whose approval status is PENDING.")
        long pendingApproval,
        @Schema(nullable = true, description = "Mean of the recorded work time over every matching record, in "
                + "hours to one decimal place. A record with no work time counts as zero. Null when no "
                + "record matches.")
        Double averageWorkHours,
        @Schema(nullable = true, description = "(present + LATE + half of HALF_DAY) / total as a percentage to "
                + "one decimal place; null when no record matches.")
        Double attendanceRate) {
}
