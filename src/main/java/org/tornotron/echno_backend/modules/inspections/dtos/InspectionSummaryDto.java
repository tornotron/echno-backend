package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.ComplianceRiskLevel;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionOrigin;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import org.tornotron.echno_backend.modules.inspections.InspectionType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One row of the inspection list (#1154): the scalar fields a list or card shows, with the
 * project and inspector named, and none of the check items or defects the full record carries.
 */
@Schema(description = "An inspection as a list row: its scalar fields and counts, the project and "
        + "inspector by name, and no check items or defects. Read the inspection by id for those.")
public record InspectionSummaryDto(
        UUID id,
        String inspectionNumber,
        String title,
        InspectionType type,
        InspectionCategory category,
        @Schema(description = "Trade slug. Null on safety and compliance inspections.", nullable = true)
        String trade,
        @Schema(nullable = true) UUID tradeId,
        @Schema(nullable = true) String tradeName,
        InspectionStatus status,
        @Schema(nullable = true) InspectionResult result,
        @Schema(nullable = true) Long projectId,
        @Schema(description = "Display name of the project. Null where projectId is null.", nullable = true)
        String projectName,
        @Schema(nullable = true) String location,
        @Schema(nullable = true) String areaInspected,
        @Schema(nullable = true) LocalDate scheduledDate,
        @Schema(nullable = true) String scheduledTime,
        @Schema(nullable = true) Long inspectorId,
        @Schema(description = "Name of the inspector. Null where inspectorId is null or names no "
                + "employee of this organization.", nullable = true)
        String inspectorName,
        @Schema(nullable = true) Long contractorId,
        int totalCheckPoints,
        int passedCheckPoints,
        int failedCheckPoints,
        int defectsFound,
        InspectionOrigin origin,
        @Schema(nullable = true) ComplianceRiskLevel riskLevel,
        @Schema(nullable = true) UUID spatialNodeId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    /** The same row with the project and inspector named; the mapper leaves both null. */
    public InspectionSummaryDto withNames(String project, String inspector) {
        return new InspectionSummaryDto(id, inspectionNumber, title, type, category, trade, tradeId,
                tradeName, status, result, projectId, project, location, areaInspected, scheduledDate,
                scheduledTime, inspectorId, inspector, contractorId, totalCheckPoints,
                passedCheckPoints, failedCheckPoints, defectsFound, origin, riskLevel, spatialNodeId,
                createdAt, updatedAt);
    }
}
