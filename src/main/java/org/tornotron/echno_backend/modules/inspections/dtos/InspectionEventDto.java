package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventActorType;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventSubjectType;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/** One timeline entry as the web app reads it. */
@Schema(description = "One entry of an inspection's history.")
public record InspectionEventDto(UUID id,
                                 InspectionEventSubjectType subjectType,
                                 UUID subjectId,
                                 UUID inspectionId,
                                 Long projectId,
                                 String eventType,
                                 InspectionEventActorType actorType,
                                 String actorId,
                                 LocalDateTime occurredAt,
                                 Map<String, Object> before,
                                 Map<String, Object> after,
                                 String note,
                                 String requestId,
                                 @Schema(description = "Name of the person who acted. Set only for a USER "
                                         + "actor who resolves to a name; null for devices, models, jobs "
                                         + "and people no longer on record.", nullable = true)
                                 String actorName) {
}
