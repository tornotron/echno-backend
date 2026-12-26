package org.tornotron.echno_backend.modules.toolboxtalks.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

@Schema(description = "Changes a drafted toolbox talk. A recorded talk no longer changes.")
public record UpdateToolboxTalkRequest(
        @Schema(description = "Id of the site structure node.")
        UUID spatialNodeId,
        @Schema(description = "Subject of the talk.")
        @NotBlank @Size(max = 200) String topic,
        @Schema(description = "Calendar date of the talk at the site.")
        @NotNull LocalDate talkDate,
        @Schema(description = "Local time of day at the site, or null.")
        LocalTime talkTime,
        @Schema(description = "Employee id of the person giving the talk.")
        @NotNull Long conductorEmployeeId,
        @Schema(description = "Free-text notes.")
        @Size(max = 4000) String notes
) {}
