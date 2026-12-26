package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventActorType;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventSubjectType;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/** One timeline entry as the web app reads it. */
@Schema(description = "One entry of an inspection's history.")
public record InspectionEventDto(@Schema(description = "Event id.") UUID id,
                                 @Schema(description = "Kind of record changed.")
                                 InspectionEventSubjectType subjectType,
                                 @Schema(description = "Id of the record changed.")
                                 UUID subjectId,
                                 @Schema(description = "Id of the inspection.")
                                 UUID inspectionId,
                                 @Schema(description = "Id of the project.")
                                 Long projectId,
                                 @Schema(description = "What happened.")
                                 String eventType,
                                 @Schema(description = "Kind of actor.")
                                 InspectionEventActorType actorType,
                                 @Schema(description = "Identifier of the person, device, model or job that acted.")
                                 String actorId,
                                 @Schema(description = "UTC time of the event.")
                                 LocalDateTime occurredAt,
                                 @Schema(description = "State before the change, or null.")
                                 Map<String, Object> before,
                                 @Schema(description = "State after the change, or null.")
                                 Map<String, Object> after,
                                 @Schema(description = "Note given with the action, or null.")
                                 String note,
                                 @Schema(description = "Id of the API request that caused it, or null.")
                                 String requestId,
                                 @Schema(description = "Name of the person who acted. Set only for a USER "
                                         + "actor who resolves to a name; null for devices, models, jobs "
                                         + "and people no longer on record.", nullable = true)
                                 String actorName) {
}
