package org.tornotron.echno_backend.modules.workprogress.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.modules.workprogress.domain.DelayReason;
import org.tornotron.echno_backend.modules.workprogress.domain.ProgressOutcome;

@Schema(description = "One progress inspection of a schedule activity, as recorded. The planned finish and the delay are the "
        + "values at the time it was recorded.")
public record ProgressInspectionDto(
        @Schema(description = "Progress inspection id.")
        UUID id,
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Id of the schedule activity.")
        Long wbsElementId,
        @Schema(description = "wbsCode of the activity inspected.", example = "1.2.3")
        String wbsCode,
        @Schema(description = "Title of the activity inspected.", example = "RCC Column Casting - Block A")
        String activityTitle,
        @Schema(description = "Calendar date of the inspection on site.")
        LocalDate inspectionDate,
        @Schema(description = "Result of the inspection.")
        ProgressOutcome outcome,
        @Schema(description = "Percent of the activity complete, 0 to 100.")
        BigDecimal percentComplete,
        @Schema(description = "Date the activity started, or null.")
        LocalDate actualStartDate,
        @Schema(description = "Date the activity finished, or null.")
        LocalDate actualFinishDate,
        @Schema(description = "Expected finish date, or null.")
        LocalDate forecastFinishDate,
        @Schema(description = "The activity's planned finish when the inspection was recorded.")
        LocalDate plannedFinishDate,
        @Schema(description = "Days behind the planned finish when recorded; 0 when on time, null with no planned finish.")
        Integer delayDays,
        @Schema(description = "Reason category of the delay, or null.")
        DelayReason delayReason,
        @Schema(description = "Explanation of the delay, or null.")
        String delayNotes,
        @Schema(description = "Id of the site structure node.")
        UUID spatialNodeId,
        @Schema(description = "Free-text remarks.")
        String remarks,
        @Schema(description = "Employee who recorded it.")
        Long inspectorEmployeeId,
        @Schema(description = "Name of the employee who recorded it.", example = "Ravi Kumar")
        String inspectorName,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt
) {}
