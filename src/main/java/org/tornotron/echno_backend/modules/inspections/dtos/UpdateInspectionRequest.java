package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import org.tornotron.echno_backend.modules.inspections.InspectionType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Full replacement of an inspection, apart from the project it is against, which
 * is fixed at creation. Status is set directly and the result is optional (set
 * once the inspection is concluded). The category falls back to the one derived
 * from the type when it is omitted. The check items and defects are rebuilt from
 * the payload and the summary counts recomputed from them.
 */
@Schema(description = "Payload to fully replace an existing inspection, including its status, result, checklist items and defects.")
public record UpdateInspectionRequest(
        @Schema(description = "Short title of the inspection.", example = "Foundation Pour - Block C")
        @NotBlank @Size(max = 200) String title,
        @Schema(description = "Category of inspection.", example = "SAFETY")
        @NotNull InspectionType type,
        @Schema(description = "Top-level grouping the inspection belongs to. Derived from the type when omitted.", example = "qa-qc")
        InspectionCategory category,
        @Schema(description = "QA/QC stage or trade the inspection covers, as its slug. Left unset for safety and compliance inspections. Resolved against the organization's trades; tradeId may be sent instead.", example = "reinforcement")
        String trade,
        @Schema(description = "Id of the organization's trade row. Takes precedence over trade when both are sent.", nullable = true)
        UUID tradeId,
        @Schema(description = "Current lifecycle status of the inspection.", example = "COMPLETED")
        @NotNull InspectionStatus status,
        @Schema(description = "Overall result once the inspection is concluded.", example = "PASSED")
        InspectionResult result,
        @Schema(description = "Id of the project this inspection is against. Fixed when the inspection is "
                + "created: send the stored id or omit the field. A different id is rejected with 400.",
                example = "14")
        Long projectId,
        @Schema(description = "Site or building location of the inspection.", example = "Block C, Ground Floor")
        @Size(max = 300) String location,
        @Schema(description = "Specific area inspected within the location.", example = "Column grid C3-C6")
        @Size(max = 300) String areaInspected,
        @Schema(description = "Reference to the drawing used during the inspection.", example = "DWG-STR-014 Rev C")
        @Size(max = 200) String drawingReference,
        @Schema(description = "Date the inspection is scheduled for.", example = "2026-08-25")
        @NotNull LocalDate scheduledDate,
        @Schema(description = "Scheduled time of day.", example = "10:00")
        @Size(max = 20) String scheduledTime,
        @Schema(description = "Actual start time of the inspection.", example = "2026-08-25T10:05:00")
        LocalDateTime actualStartTime,
        @Schema(description = "Actual end time of the inspection.", example = "2026-08-25T11:20:00")
        LocalDateTime actualEndTime,
        @Schema(description = "Duration of the inspection in minutes.", example = "75")
        @PositiveOrZero Integer duration,
        @Schema(description = "Id of the employee performing the inspection.", example = "8")
        @NotNull Long inspectorId,
        @Schema(description = "Id of the contractor whose work is being inspected, if applicable.", example = "3")
        Long contractorId,
        @Schema(description = "Name of the client's representative present at the inspection.", example = "K. Suresh")
        @Size(max = 200) String clientRepresentative,
        @Schema(description = "Names of other attendees present.", example = "[\"Ravi Kumar\", \"Priya Nair\"]")
        List<@Size(max = 200) String> attendees,
        @Schema(description = "Weather conditions at the time of inspection.", example = "Clear, dry")
        @Size(max = 200) String weatherConditions,
        @Schema(description = "Ambient temperature at the time of inspection.", example = "31C")
        @Size(max = 50) String temperature,
        @Schema(description = "Checklist items, replacing any previously recorded for this inspection.")
        @Valid List<InspectionCheckItemRequest> checkItems,
        @Schema(description = "Defects, replacing any previously recorded for this inspection.")
        @Valid List<InspectionDefectRequest> defects,
        @Schema(description = "Site structure node the inspection covers, any level of the project's "
                + "tree. Null keeps the free-text location, areaInspected and drawingReference as "
                + "the only place; with a node set they read as a location note.", nullable = true)
        UUID spatialNodeId,
        @Schema(description = "The version field of the inspection as the editor loaded it. When it is "
                + "no longer current, someone else saved in between and the update is refused with "
                + "409; reload and apply the change again. Omitting it skips the check, which is "
                + "kept only for clients that predate it.", nullable = true, example = "3")
        Long version
) {

    /** The payload without a version, for callers that do not take part in the stale-copy check. */
    public UpdateInspectionRequest(String title, InspectionType type, InspectionCategory category,
                                   String trade, UUID tradeId, InspectionStatus status,
                                   InspectionResult result, Long projectId, String location,
                                   String areaInspected, String drawingReference,
                                   LocalDate scheduledDate, String scheduledTime,
                                   LocalDateTime actualStartTime, LocalDateTime actualEndTime,
                                   Integer duration, Long inspectorId, Long contractorId,
                                   String clientRepresentative, List<String> attendees,
                                   String weatherConditions, String temperature,
                                   List<InspectionCheckItemRequest> checkItems,
                                   List<InspectionDefectRequest> defects, UUID spatialNodeId) {
        this(title, type, category, trade, tradeId, status, result, projectId, location,
                areaInspected, drawingReference, scheduledDate, scheduledTime, actualStartTime,
                actualEndTime, duration, inspectorId, contractorId, clientRepresentative, attendees,
                weatherConditions, temperature, checkItems, defects, spatialNodeId, null);
    }

    /** The same payload naming the version it was made from. */
    public UpdateInspectionRequest withVersion(Long expected) {
        return new UpdateInspectionRequest(title, type, category, trade, tradeId, status, result,
                projectId, location, areaInspected, drawingReference, scheduledDate, scheduledTime,
                actualStartTime, actualEndTime, duration, inspectorId, contractorId,
                clientRepresentative, attendees, weatherConditions, temperature, checkItems,
                defects, spatialNodeId, expected);
    }
}
