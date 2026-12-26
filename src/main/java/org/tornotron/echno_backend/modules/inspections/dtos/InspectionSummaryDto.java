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
        @Schema(description = "Inspection id.")
        UUID id,
        @Schema(description = "Document number of the inspection.")
        String inspectionNumber,
        @Schema(description = "Short title.")
        String title,
        @Schema(description = "Type of inspection.")
        InspectionType type,
        @Schema(description = "Category of the inspection.")
        InspectionCategory category,
        @Schema(description = "Trade slug. Null on safety and compliance inspections.", nullable = true)
        String trade,
        @Schema(description = "Id of the organisation's trade row, or null.", nullable = true) UUID tradeId,
        @Schema(description = "Display name of the trade, or null.", nullable = true) String tradeName,
        @Schema(description = "Stage of the inspection.")
        InspectionStatus status,
        @Schema(description = "Overall outcome; null until concluded.", nullable = true) InspectionResult result,
        @Schema(description = "Id of the project.", nullable = true) Long projectId,
        @Schema(description = "Display name of the project. Null where projectId is null.", nullable = true)
        String projectName,
        @Schema(description = "Site or building location, or null.", nullable = true) String location,
        @Schema(description = "Area inspected within the location.", nullable = true) String areaInspected,
        @Schema(description = "Scheduled calendar date at the site, or null.", nullable = true) LocalDate scheduledDate,
        @Schema(description = "Scheduled time of day, or null.", nullable = true) String scheduledTime,
        @Schema(description = "Employee performing it, or null if unassigned.", nullable = true) Long inspectorId,
        @Schema(description = "Name of the inspector. Null where inspectorId is null or names no "
                + "employee of this organization.", nullable = true)
        String inspectorName,
        @Schema(description = "Contractor whose work is inspected, or null.", nullable = true) Long contractorId,
        @Schema(description = "Number of check points.")
        int totalCheckPoints,
        @Schema(description = "Number of check points passed.")
        int passedCheckPoints,
        @Schema(description = "Number of check points failed.")
        int failedCheckPoints,
        @Schema(description = "Number of defects.")
        int defectsFound,
        @Schema(description = "How the inspection came to be created.")
        InspectionOrigin origin,
        @Schema(description = "Risk rating, or null.", nullable = true) ComplianceRiskLevel riskLevel,
        @Schema(description = "Id of the site structure node.", nullable = true) UUID spatialNodeId,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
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
