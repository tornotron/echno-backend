package org.tornotron.echno_backend.people.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** One day of attendance figures. */
@Schema(description = "One day's attendance figures.")
public record AttendanceDay(
        @Schema(description = "The day.", example = "2026-12-22")
        LocalDate date,
        @Schema(nullable = true, description = "Present as a percentage of expected, to one decimal. Null on a "
                + "non-working day or when nobody was expected.", example = "84.2")
        Double percent,
        @Schema(description = "People with a morning clock-in that day, records still pending regularization "
                + "included.", example = "96")
        int present,
        @Schema(description = "People expected: headcount minus those on full-day approved leave who did not clock "
                + "in. Half-day leave stays expected.", example = "114")
        int expected) {
}
