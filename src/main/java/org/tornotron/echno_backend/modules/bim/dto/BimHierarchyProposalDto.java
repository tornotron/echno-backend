package org.tornotron.echno_backend.modules.bim.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Building > Floor > Zone > Element tree proposed from a version's IfcBuilding,
 * IfcBuildingStorey and IfcSpace containment, with the construction elements under each.
 * Nothing in it exists in the spatial hierarchy until confirmed; {@code matchedNodeId} says
 * which entries already have a node carrying that GlobalId.
 */
@Schema(description = "A proposed site structure from an IFC's spatial containment, pending confirmation.")
@JsonIgnoreProperties(ignoreUnknown = true)
public record BimHierarchyProposalDto(
        @Schema(description = "Model version it was read from.")
        UUID versionId,
        @Schema(description = "UTC time the proposal was made.")
        LocalDateTime generatedAt,
        @Schema(description = "UTC time confirmed, or null.")
        LocalDateTime confirmedAt,
        @Schema(description = "Proposed buildings.")
        List<ProposedBuilding> buildings,
        @Schema(description = "buildings, floors, zones, elements proposed; matched; unplaced (no storey).")
        Map<String, Integer> counts,
        @Schema(description = "What the last confirmation did, or null.") BimHierarchyConfirmResult confirmation
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "A building found in a BIM model, proposed for the site structure.")
    public record ProposedBuilding(@Schema(description = "IFC GlobalId.") String globalId, @Schema(description = "Display name.") String name, @Schema(description = "Proposed short code.") String code, @Schema(description = "Existing site node it matches, or null.") UUID matchedNodeId,
                                   @Schema(description = "Floors of the building.")
                                   List<ProposedFloor> floors) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "A floor found in a BIM model, proposed for the site structure.")
    public record ProposedFloor(@Schema(description = "IFC GlobalId.") String globalId, @Schema(description = "Display name.") String name, @Schema(description = "Proposed short code.") String code, @Schema(description = "Negative for basements, 0 for ground.") Integer levelIndex, @Schema(description = "Storey elevation from the IFC, in model units.") Double elevation,
                                @Schema(description = "Existing site node it matches, or null.")
                                UUID matchedNodeId, @Schema(description = "Zones on the floor.") List<ProposedZone> zones) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "A zone found in a BIM model, proposed for the site structure.")
    public record ProposedZone(@Schema(description = "IFC GlobalId, or null.") String globalId, @Schema(description = "Display name.") String name, @Schema(description = "Proposed short code.") String code, @Schema(description = "True for a zone added to hold elements in no space.") boolean defaultZone, @Schema(description = "Existing site node it matches, or null.") UUID matchedNodeId,
                               @Schema(description = "Elements in the zone.")
                               List<ProposedElement> elements) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(description = "An element found in a BIM model, proposed for the site structure.")
    public record ProposedElement(@Schema(description = "IFC GlobalId.") String globalId, @Schema(description = "IFC entity type.") String ifcType, @Schema(description = "Display name.") String name, @Schema(description = "Proposed short code.") String code, @Schema(description = "Proposed element type slug.") String elementType,
                                  @Schema(description = "Existing site node it matches, or null.")
                                  UUID matchedNodeId) {}
}
