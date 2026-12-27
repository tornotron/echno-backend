package org.tornotron.echno_backend.holiday.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.util.List;

@Schema(description = "The days of the week the organization works. Monday to Friday until the "
        + "organization changes it.")
public record WorkingWeekDto(
        @Schema(description = "Id of the organization.", example = "2")
        Long organizationId,

        @Schema(description = "The working days, in weekday order.", example = "[\"MONDAY\", \"TUESDAY\", "
                + "\"WEDNESDAY\", \"THURSDAY\", \"FRIDAY\"]")
        List<DayOfWeek> workingDays
) {
}
