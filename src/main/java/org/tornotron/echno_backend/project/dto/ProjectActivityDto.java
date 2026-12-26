package org.tornotron.echno_backend.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Projects started and completed over a year or a month, counted over the same search and access
 * filter as the project listing (#1130).
 */
@Schema(description = "Projects started and completed over a year or a month.")
public record ProjectActivityDto(
        @Schema(description = "The year counted.")
        int year,
        @Schema(nullable = true, description = "The month counted, 1 to 12; null when the whole year is.")
        Integer month,
        @Schema(description = "The twelve months of the year, or the weeks of the month (days 1 to 7, 8 to 14 and so on).")
        List<Bucket> buckets,
        @Schema(description = "The current year and every year a visible project started in, newest first.")
        List<Integer> years) {

    @Schema(name = "ProjectActivityBucket", description = "One month, or one week of a month.")
    public record Bucket(
            @Schema(description = "Month number, or week number within the month, from 1.")
            int number,
            @Schema(description = "Projects starting in it, by start date, or creation date when there is none.")
            long started,
            @Schema(description = "Completed projects whose end date falls in it.")
            long completed) {
    }
}
