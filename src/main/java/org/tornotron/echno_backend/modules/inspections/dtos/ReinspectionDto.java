package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.ReinspectionOutcome;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "A follow-up inspection of work that failed.")
public record ReinspectionDto(@Schema(description = "Reinspection id.") UUID id,
                              @Schema(description = "Id of the project.")
                              Long projectId,
                              @Schema(description = "NCR being rechecked, or null.")
                              UUID ncrId,
                              @Schema(description = "Defect being rechecked, or null.")
                              UUID defectId,
                              @Schema(description = "Inspection that failed.")
                              UUID originalInspectionId,
                              @Schema(description = "Inspection carrying out the recheck, or null.")
                              UUID reinspectionInspectionId,
                              @Schema(description = "Number of this attempt, from 1.")
                              int sequence,
                              @Schema(description = "Who requested it.")
                              Long requestedById,
                              @Schema(description = "UTC time requested.")
                              LocalDateTime requestedAt,
                              @Schema(description = "Employee assigned, or null.")
                              Long assignedInspectorId,
                              @Schema(description = "Date it is due, or null.")
                              LocalDate targetDate,
                              @Schema(description = "Result of the reinspection, or null while open.")
                              ReinspectionOutcome outcome,
                              @Schema(description = "Who recorded it, or null.")
                              Long outcomeById,
                              @Schema(description = "UTC time the outcome was recorded, or null.")
                              LocalDateTime outcomeAt,
                              @Schema(description = "Free-text remarks.")
                              String remarks,
                              @Schema(description = "UTC time the record was created.")
                              LocalDateTime createdAt,
                              @Schema(description = "UTC time of the last change.")
                              LocalDateTime updatedAt) {
}
