package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Schema(description = "Partial update to an attendance settings profile. Only the fields provided are changed.")
public record AttendanceSettingsPatchDto(
        @Schema(description = "Display name for this settings profile.", example = "Standard Site Attendance")
        String settingName,

        @Schema(description = "Number of check-in/out cycles expected per day.", example = "2")
        Integer checkInOutCycles,

        @Schema(description = "Whether a photo is required on check-in.", example = "true")
        Boolean photoRequiredOnCheckIn,

        @Schema(description = "Whether a photo is required on check-out.", example = "true")
        Boolean photoRequiredOnCheckOut,

        @Schema(description = "Whether GPS coordinates are required on clock events.", example = "true")
        Boolean geolocationRequired,

        @Schema(description = "Radius in metres around the project within which a clock event is considered on site.", example = "100")
        @Min(50)
        @Max(5000)
        Integer geofenceRadiusMeters,

        @Schema(description = "Whether movements away from the checked-in location must be logged.", example = "true")
        Boolean movementTrackingEnabled,

        @Schema(description = "Whether a photo is required when logging a movement.", example = "false")
        Boolean movementPhotoRequired,

        @Schema(description = "Whether GPS coordinates are required when logging a movement.", example = "true")
        Boolean movementGeolocationRequired,

        @Schema(description = "Whether an employee who has not clocked in is marked absent automatically once "
                + "autoMarkAbsentAfterHours has passed. Off unless turned on.", example = "false")
        Boolean autoMarkAbsentEnabled,

        @Schema(description = "Hours after shift start with no clock event before the employee is auto-marked absent.", example = "4")
        Integer autoMarkAbsentAfterHours,

        @Schema(description = "Whether an employee can submit their own regularization requests.", example = "true")
        Boolean allowSelfRegularization,

        @Schema(description = "Whether a manager must approve a regularization request before it takes effect.", example = "true")
        Boolean regularizationApprovalRequired,

        @Schema(description = "Maximum number of regularization days allowed per employee per month.", example = "3")
        Integer maxRegularizationDaysPerMonth,

        @Schema(description = "Id of the shift timing to use when a check-in does not specify one.", example = "5")
        Long defaultShiftTimingId
) {
}
