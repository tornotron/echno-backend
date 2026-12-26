package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.Map;

/**
 * Headline figures for the inspections a caller can see, counted in the database over the same
 * filters and project reach as the listing (#1130), so they hold however many inspections there
 * are and whatever page a client is on.
 *
 * <p>The rules behind the derived figures are the backend's, so every client shows the same
 * numbers:
 * <ul>
 *   <li>Every inspection the listing returns is counted in {@code total} and the breakdowns,
 *       suggested and cancelled ones included, so the total agrees with the listing's.</li>
 *   <li>The pass rate is judged only on inspections that have a verdict. Passed with remarks is a
 *       pass. An inspection carried out but not yet reviewed (completed) has no verdict, so it
 *       neither raises nor lowers the rate; it is reported in {@code awaitingVerdict} instead.
 *       Suggested, scheduled, in-progress and cancelled inspections take no part in it.</li>
 * </ul>
 */
@Schema(description = "Headline figures for the inspections the caller can see, over the listing's filters.")
public record InspectionStatsDto(
        @Schema(description = "Every inspection matching the filters, whatever its status.")
        long total,
        @Schema(description = "Count per status, keyed by the status wire value (scheduled, in-progress, ...). "
                + "Every status is present, zero when none match.")
        Map<String, Long> byStatus,
        @Schema(description = "Count per category, keyed by the category wire value (safety, qa-qc, compliance, other). "
                + "Every category is present.")
        Map<String, Long> byCategory,
        @Schema(description = "Count per recorded result, keyed by the result wire value. Every result is present; "
                + "inspections with no result recorded are not in this map.")
        Map<String, Long> byResult,
        @Schema(description = "Scheduled or in progress: work on the books and not yet carried out.")
        long open,
        @Schema(description = "Open inspections whose scheduled date is before today in the sites' zone.")
        long overdue,
        @Schema(description = "Completed, passed, passed with remarks or failed.")
        long concluded,
        @Schema(description = "Completed but not yet given a verdict.")
        long awaitingVerdict,
        @Schema(description = "Passed, including passed with remarks.")
        long passed,
        @Schema(description = "Failed.")
        long failed,
        @Schema(nullable = true, description = "passed / (passed + failed) as a percentage to one decimal place; "
                + "null when no inspection has a verdict.")
        Double passRate,
        @Schema(description = "Defects recorded across every matching inspection.")
        long defectsFound,
        @Schema(nullable = true, description = "Mean checklist compliance of the concluded inspections, as a percentage "
                + "to one decimal place. Each inspection scores passed check points over assessed ones, and one with "
                + "none assessed scores 0. Null when none is concluded.")
        Double averageCompliance,
        @Schema(nullable = true, description = "Start of the period counted, inclusive; null when no from was given.")
        LocalDate from,
        @Schema(nullable = true, description = "End of the period counted, inclusive; null when no to was given.")
        LocalDate to,
        @Schema(nullable = true, description = "The same figures for the period of equal length just before from..to, "
                + "for showing the change. Present only when both from and to are given; its own previousPeriod is null.")
        InspectionStatsDto previousPeriod) {

    /** These figures with the previous period attached. */
    public InspectionStatsDto withPreviousPeriod(InspectionStatsDto previous) {
        return new InspectionStatsDto(total, byStatus, byCategory, byResult, open, overdue, concluded,
                awaitingVerdict, passed, failed, passRate, defectsFound, averageCompliance, from, to, previous);
    }
}
