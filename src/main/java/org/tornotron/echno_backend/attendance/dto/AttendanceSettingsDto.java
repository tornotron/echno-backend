package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.time.LocalDateTime;

@Schema(description = "Attendance settings profile in force for an organization or a single project.")
@Builder
public record AttendanceSettingsDto(
        @Schema(description = "Id of this settings profile.", example = "3")
        Long id,

        @Schema(description = "Id of the owning organization.", example = "1")
        Long organizationId,

        @Schema(description = "Id of the project this profile applies to, or null for the organization-level default.", example = "12", nullable = true)
        Long projectId,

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

        @Schema(description = "Shift timing used when a check-in does not specify one.")
        ShiftTimingDto defaultShiftTiming,

        @Schema(description = "Whether this settings profile is currently in effect.", example = "true")
        Boolean isActive,

        @Schema(description = "Timestamp the settings profile was created.", example = "2026-01-15T09:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp the settings profile was last updated.", example = "2026-02-10T11:30:00")
        LocalDateTime updatedAt
) {
}
