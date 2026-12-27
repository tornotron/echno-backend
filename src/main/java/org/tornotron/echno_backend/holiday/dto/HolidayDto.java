package org.tornotron.echno_backend.holiday.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "One declared holiday of the organization.")
public record HolidayDto(
        @Schema(description = "Id of the holiday.", example = "12")
        Long id,

        @Schema(description = "Id of the organization the holiday belongs to.", example = "2")
        Long organizationId,

        @Schema(description = "The date of the holiday.", example = "2026-10-02")
        LocalDate holidayDate,

        @Schema(description = "Name of the holiday.", example = "Gandhi Jayanti")
        String name,

        @Schema(nullable = true, description = "A note about the holiday. Null where none was written.",
                example = "National holiday")
        String description,

        @Schema(description = "Time the holiday was declared.", example = "2026-01-05T10:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Time the holiday was last changed.", example = "2026-01-05T10:00:00")
        LocalDateTime updatedAt
) {
}
