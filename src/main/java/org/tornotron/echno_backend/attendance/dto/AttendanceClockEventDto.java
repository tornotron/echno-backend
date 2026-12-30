package org.tornotron.echno_backend.attendance.dto;

import lombok.Builder;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.attendance.enums.ClockEventType;

import java.time.LocalDateTime;

@Schema(description = "Payload to record a clock event against an existing attendance record.")
@Builder(toBuilder = true)
public record AttendanceClockEventDto(
        @Schema(description = "Id of the attendance record the event belongs to.", example = "781")
        @NotNull
        Long attendanceId,

        @Schema(description = "Type of clock event.", example = "LUNCH_BREAK_START")
        @NotNull
        ClockEventType eventType,

        @Schema(
                description = "Site-local wall-clock time of the event, with no timezone offset. A value carrying an offset or a trailing Z is rejected: the field has no offset to store it in, so accepting one would silently shift the recorded time and, near midnight, the attendance date with it.",
                example = "2026-01-15T13:00:00")
        @NotNull
        @JsonFormat(shape = JsonFormat.Shape.STRING, lenient = OptBoolean.FALSE)
        LocalDateTime eventTimestamp,

        @Schema(description = "Latitude captured for the event, from the submitting device. On a request a supervisor makes for somebody else this is the supervisor's own position: it is measured against the project's geofence and the request is refused with a 422 when it falls outside, so a client marking for the team has to send it.", example = "13.0827")
        Double latitude,

        @Schema(description = "Longitude captured for the event.", example = "80.2707")
        Double longitude,

        @Schema(description = "GPS accuracy of the captured coordinates, in metres.", example = "8.5")
        Double gpsAccuracy,

        @Schema(description = "Altitude captured for the event, in metres.", example = "12.0")
        Double altitude,

        @Schema(description = "URL of the photo captured with the event, if any.", example = "https://storage.echno.xyz/clock-events/781-lunch.jpg")
        String photoUrl,

        @Schema(description = "Platform the event was recorded from.", example = "android")
        String devicePlatform,

        @Schema(description = "Identifier of the device used to record the event.", example = "device-8f3a21")
        String deviceId,

        @Schema(description = "IP address of the device at the time of the event.", example = "10.24.6.41")
        String ipAddress,

        @Schema(description = "Optional remarks about the event.", example = "Left site briefly for a material delivery")
        String remarks,

        @Schema(description = "Why the employee is marking attendance from outside the project's "
                + "geofence. Required only when they are marking their own attendance and the captured "
                + "position falls outside the site boundary; the punch is accepted and the day is then "
                + "held for their reporting manager to approve.",
                example = "Working from head office today for the client review")
        @Size(max = 500)
        String geofenceExceptionReason
) {
}
