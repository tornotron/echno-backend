package org.tornotron.echno_backend.attendance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;
import org.tornotron.echno_backend.common.entity.AttachmentDto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * A clock event as it is served. A field without {@code nullable = true} is one the schema, the
 * mapper or the entity behind it establishes as always present; see
 * {@code ReviewedResponseSchemas} for which is which.
 */
@Schema(description = "A single clock event within an attendance record.")
@Builder
public record ClockEventDto(
        @Schema(description = "Id of the clock event.", example = "3301")
        Long id,

        @Schema(description = "Type of clock event.", example = "MORNING_CLOCK_IN")
        ClockEventType eventType,

        @Schema(description = "Timestamp of the event.", example = "2026-01-15T09:02:00")
        LocalDateTime eventTimestamp,

        @Schema(description = "Latitude captured for the event. Null where the project does not "
                + "require a location, and null on an event written by a regularization, which "
                + "records a punch that was never taken on a device.", example = "13.0827",
                nullable = true)
        Double latitude,

        @Schema(description = "Longitude captured for the event. Null under the same conditions as "
                + "latitude, and the two are always absent or present together.", example = "80.2707",
                nullable = true)
        Double longitude,

        @Schema(description = "GPS accuracy of the captured coordinates, in metres. Null where the "
                + "device sent none, and always null on an event written by a regularization.",
                example = "8.5", nullable = true)
        Double gpsAccuracy,

        @Schema(description = "Id of the project the event was recorded against.", example = "12")
        Long projectId,

        @Schema(description = "Name of the project.", example = "Riverside Towers Phase 2")
        String projectName,

        @Schema(description = "Platform the event was recorded from. Null where the client sent none, "
                + "and always null on an event written by a regularization.", example = "android",
                nullable = true)
        String devicePlatform,

        @Schema(description = "Whether the event's coordinates fall within the project's geofence. "
                + "Null when no verdict was reached, which is the case when the project has no "
                + "coordinates, the event carries no position, or the event came from a regularization "
                + "rather than a live punch. Null is not a violation and must not be shown as one.",
                example = "true", nullable = true)
        Boolean isWithinGeofence,

        @Schema(description = "Distance from the project site at the time of the event, in metres. "
                + "Null when the geofence was not evaluated, which is exactly when isWithinGeofence "
                + "is null. A null is an absent measurement; a zero asserts the punch was taken on "
                + "the marker.", example = "45.0", nullable = true)
        Double distanceFromProject,

        @Schema(description = "The geofence radius the verdict was reached against, in metres, as it "
                + "stood at the time of the event. Null when the geofence was not evaluated.",
                example = "100", nullable = true)
        Integer geofenceRadiusMeters,

        @Schema(description = "Why the employee marked their own attendance from outside the site "
                + "boundary. Null when they did not.",
                example = "Working from head office today for the client review", nullable = true)
        String geofenceExceptionReason,

        @Schema(description = "Employee id of whoever submitted the punch. Differs from the employee "
                + "the record belongs to when a supervisor marked attendance for their team, in which "
                + "case the geofence is not evaluated because the position captured is the "
                + "supervisor's. Null when the caller resolves to no employee in this organization, "
                + "and on an event written by a regularization.",
                example = "42", nullable = true)
        Long recordedById,

        @Schema(description = "Name of the employee who submitted the punch, so a client can say "
                + "who marked it without a lookup. Set together with recordedById; a client shows "
                + "it where recordedById differs from the employee the record belongs to.",
                example = "Anand Rajashekar", nullable = true)
        String recordedByName,

        @Schema(description = "Latitude of the supervisor who marked this punch for somebody else, "
                + "captured on their device when they created the entry. Null on a punch the "
                + "employee took themselves.", example = "13.0828", nullable = true)
        Double recordedByLatitude,

        @Schema(description = "Longitude of the supervisor who marked this punch for somebody else. "
                + "Null under the same conditions as recordedByLatitude, and the two are always "
                + "absent or present together.", example = "80.2708", nullable = true)
        Double recordedByLongitude,

        @Schema(description = "How far the supervisor was from the project site when they marked "
                + "this punch, in metres. An entry from outside the fence is refused, so a value here "
                + "is always within the radius that applied. Null on a self-marked punch and when the "
                + "fence could not be measured.", example = "23.5", nullable = true)
        Double recordedByDistanceMeters,

        @Schema(description = "When the punch was written, in UTC. On a supervisor-marked punch this "
                + "is when the supervisor created the entry, which can differ from eventTimestamp, "
                + "the site-local time the punch is recorded as.",
                example = "2026-09-20T03:35:12", nullable = true)
        LocalDateTime recordedAt,

        @Schema(description = "Optional remarks about the event. Null where none were given, and "
                + "always null on an event written by a regularization.",
                example = "Reported directly to the second floor slab pour", nullable = true)
        String remarks,

        @Schema(description = "Whether this event was added through a regularization request rather than recorded live.", example = "false")
        Boolean isRegularized,

        @Schema(description = "Reason given if this event was regularized. Null on every punch taken "
                + "live on a device.", example = "Phone battery died before evening clock-out",
                nullable = true)
        String regularizationReason,

        @Schema(description = "Attachments supporting the event, for example a check-in photo. Empty "
                + "rather than null where no photo was supplied.")
        List<AttachmentDto> attachments
) {
}
