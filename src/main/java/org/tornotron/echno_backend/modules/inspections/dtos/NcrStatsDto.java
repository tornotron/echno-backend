package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.Map;

/**
 * Headline figures for the non-conformance reports a caller can see, counted in the database over
 * the same filters and project reach as the register (#1130).
 *
 * <p>Two definitions of "still to do" are both in use and both are served, so no client derives
 * either: {@code open} is everything not closed, the same set the register's {@code open=true}
 * returns and the punch list prints; {@code awaitingAction} leaves out verified reports too,
 * because their corrective work has been accepted and only the closing signature is outstanding.
 * Overdue follows the second: a verified report is not late.
 */
@Schema(description = "Headline figures for the NCRs the caller can see, over the register's filters.")
public record NcrStatsDto(
        @Schema(description = "Every NCR matching the filters, whatever its status.")
        long total,
        @Schema(description = "Not closed: the register's open=true set and the punch list.")
        long open,
        @Schema(description = "Neither verified nor closed: corrective work still to be done or accepted.")
        long awaitingAction,
        @Schema(description = "Awaiting action and past its target date, judged against today in the sites' zone.")
        long overdue,
        @Schema(description = "Count per status, keyed by the status wire value. Every status is present.")
        Map<String, Long> byStatus,
        @Schema(description = "Count per severity (critical, major, minor). Every severity is present; reports with no "
                + "severity are not in this map.")
        Map<String, Long> bySeverity,
        @Schema(description = "As bySeverity, counting only the reports awaiting action.")
        Map<String, Long> awaitingActionBySeverity,
        @Schema(nullable = true, description = "Mean days from raising to closing, over the closed reports, to one "
                + "decimal place; null when none is closed.")
        Double averageDaysToClose,
        @Schema(nullable = true, description = "Earliest raised date counted, inclusive; null when no from was given.")
        LocalDate from,
        @Schema(nullable = true, description = "Latest raised date counted, inclusive; null when no to was given.")
        LocalDate to,
        @Schema(nullable = true, description = "The same figures for the period of equal length just before from..to. "
                + "Present only when both from and to are given; its own previousPeriod is null.")
        NcrStatsDto previousPeriod) {

    /** These figures with the previous period attached. */
    public NcrStatsDto withPreviousPeriod(NcrStatsDto previous) {
        return new NcrStatsDto(total, open, awaitingAction, overdue, byStatus, bySeverity,
                awaitingActionBySeverity, averageDaysToClose, from, to, previous);
    }
}
