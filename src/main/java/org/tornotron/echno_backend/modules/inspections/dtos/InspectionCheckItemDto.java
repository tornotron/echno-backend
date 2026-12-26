package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.CheckItemStatus;

import java.math.BigDecimal;
import java.util.List;
import org.tornotron.echno_backend.project.spatial.dto.SpatialPathSegment;
import java.util.UUID;

@Schema(description = "A checklist item within an inspection, as returned by the API.")
public record InspectionCheckItemDto(
        @Schema(description = "Check item id.")
        UUID id,
        @Schema(description = "Grouping of the check point.")
        String category,
        @Schema(description = "What is to be checked.")
        String checkPoint,
        @Schema(description = "Reference specification for the check point. Null where none was "
                + "recorded.", nullable = true)
        String specification,
        @Schema(description = "Result recorded for the check point.")
        CheckItemStatus status,
        @Schema(description = "Free-text remarks recorded against the check point. Null where none "
                + "were recorded.", nullable = true)
        String remarks,
        @Schema(description = "Whether photo evidence is required.")
        boolean photosRequired,
        @Schema(description = "The check point's photos as stored: storage keys for photos added "
                + "through the photo endpoints. Send this list back unchanged on a full save to keep them.")
        List<String> photos,
        @Schema(description = "Measured value recorded on site. Null until a measurement is taken, "
                + "and on qualitative check points that carry none.", nullable = true)
        String measurement,
        @Schema(description = "Value expected per specification. Null on check points with no "
                + "numeric target.", nullable = true)
        String expectedValue,
        @Schema(description = "What makes the check point pass, copied from the checklist template "
                + "when the inspection was created. Null where the template carried none.",
                nullable = true)
        String acceptanceCriterion,
        @Schema(description = "Permitted band around the expected value, copied from the checklist "
                + "template. Null where the template carried none.", nullable = true)
        String tolerance,
        @Schema(description = "Measured value minus the expected one, computed server-side on "
                + "every save. Null wherever the two do not both parse as a number in the same "
                + "unit, which is the normal case for a qualitative check point.", nullable = true)
        BigDecimal deviation,
        @Schema(description = "IFC GlobalId of the BIM element the check point was carried out "
                + "against. Copied from the payload, which no client fills in until the BIM "
                + "viewer lands, so it is null on every row today.", nullable = true)
        String bimElementGuid,
        @Schema(description = "Priority of the check point. The service substitutes \"medium\" "
                + "wherever a payload omits it, but the column permits null, so a row loaded "
                + "outside the application can carry none.", nullable = true)
        String priority,
        @Schema(description = "Site structure node the check point covers, or null where only the free-text "
                + "location was recorded.", nullable = true)
        UUID spatialNodeId,
        @Schema(description = "Ordered ancestors from the building down to spatialNodeId, for a "
                + "breadcrumb with no second call. Empty when spatialNodeId is null.")
        List<SpatialPathSegment> spatialPath,
        @Schema(description = "A short-lived download URL for each entry of photos, in the same order, "
                + "for displaying it. Signed for one hour; read the inspection again for fresh ones. An "
                + "entry is null where the photo reference does not name an object Echno stores. Send "
                + "photos, never these URLs, back on a save.")
        List<String> photoUrls
) {

    /** The same record with the breadcrumb filled in; the mapper leaves it empty. */
    public InspectionCheckItemDto withSpatialPath(List<SpatialPathSegment> path) {
        return new InspectionCheckItemDto(
                id, category, checkPoint, specification, status, remarks, photosRequired, photos,
                measurement, expectedValue, acceptanceCriterion, tolerance, deviation,
                bimElementGuid, priority, spatialNodeId, path, photoUrls);
    }

    /** The same record with the display URLs filled in; the mapper leaves them empty. */
    public InspectionCheckItemDto withPhotoUrls(List<String> urls) {
        return new InspectionCheckItemDto(
                id, category, checkPoint, specification, status, remarks, photosRequired, photos,
                measurement, expectedValue, acceptanceCriterion, tolerance, deviation,
                bimElementGuid, priority, spatialNodeId, spatialPath, urls);
    }
}
