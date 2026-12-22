package org.tornotron.echno_backend.people.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Headcount: employees in the active, probation or onLeave status who had joined by the date.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Employees in the active, probation or onLeave status who had joined by the date, and how "
        + "many of them have approved leave on it.")
public record HeadcountSection(
        @Schema(description = "Whether the caller may see this section.", example = "GRANTED")
        SectionAccess access,
        @Schema(nullable = true, description = "Headcount. Null when access is DENIED.", example = "120")
        Integer total,
        @Schema(nullable = true, description = "Of the headcount, employees in the active status.", example = "104")
        Integer active,
        @Schema(nullable = true, description = "Of the headcount, employees in the probation status.", example = "12")
        Integer probation,
        @Schema(nullable = true, description = "Of the headcount, employees whose status HR set to onLeave "
                + "(extended absence).", example = "4")
        Integer onLeaveStatus,
        @Schema(nullable = true, description = "Of the headcount, employees with approved leave on the date, "
                + "whole day or half.", example = "7")
        Integer onLeave,
        @Schema(nullable = true, description = "Of onLeave, those on a half day.", example = "2")
        Integer onHalfDayLeave) {

    public static HeadcountSection denied() {
        return new HeadcountSection(SectionAccess.DENIED, null, null, null, null, null, null);
    }
}
