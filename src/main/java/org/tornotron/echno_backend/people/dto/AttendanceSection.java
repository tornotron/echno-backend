package org.tornotron.echno_backend.people.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Attendance for the date, the same weekday a week earlier, and the last five working days. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Attendance for the date, against the same weekday a week earlier, with the last five "
        + "working days up to the date. Computed live from attendance and leave.")
public record AttendanceSection(
        @Schema(description = "Whether the caller may see this section.", example = "GRANTED")
        SectionAccess access,
        @Schema(nullable = true, description = "The date's figures. Null when access is DENIED.")
        AttendanceDay today,
        @Schema(nullable = true, description = "The same weekday seven days earlier. Null when access is DENIED.")
        AttendanceDay lastWeek,
        @Schema(nullable = true, description = "The date's percentage minus last week's, in percentage points. Null "
                + "when either is null.", example = "2.4")
        Double vsLastWeek,
        @Schema(nullable = true, description = "The last five working days up to and including the date, oldest "
                + "first. Null when access is DENIED.")
        List<AttendanceDay> trend) {

    public static AttendanceSection denied() {
        return new AttendanceSection(SectionAccess.DENIED, null, null, null, null);
    }
}
