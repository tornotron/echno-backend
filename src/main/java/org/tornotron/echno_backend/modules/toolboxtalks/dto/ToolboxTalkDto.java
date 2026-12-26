package org.tornotron.echno_backend.modules.toolboxtalks.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.toolboxtalks.domain.ToolboxTalkStatus;

@Schema(description = "One toolbox talk of the current tenant, with the employees who attended.")
public record ToolboxTalkDto(
        @Schema(description = "Talk id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Id of the site structure node.")
        UUID spatialNodeId,
        @Schema(description = "Subject of the talk.")
        String topic,
        @Schema(description = "Calendar date of the talk at the site.")
        LocalDate talkDate,
        @Schema(description = "Local time of day at the site, or null.")
        LocalTime talkTime,
        @Schema(description = "Employee who gave the talk.")
        Long conductorEmployeeId,
        @Schema(description = "Employees who attended.")
        List<ToolboxTalkAttendeeDto> attendees,
        @Schema(description = "Free-text notes.")
        String notes,
        @Schema(description = "State of the talk.")
        ToolboxTalkStatus status,
        @Schema(description = "UTC time the talk was recorded as held, or null while a draft.")
        LocalDateTime recordedAt,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt
) {}
