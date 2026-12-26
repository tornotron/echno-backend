package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.modules.inspections.DefectAnnotationShape;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "A mark drawn over one defect photo. Coordinates are fractions of the image "
        + "width and height, so the mark holds its place at any rendered size.")
public record DefectPhotoAnnotationDto(
        @Schema(description = "Annotation id.")
        UUID id,
        @Schema(description = "Id of the inspection.")
        UUID inspectionId,
        @Schema(description = "Storage reference of the annotated photo.")
        String photo,
        @Schema(description = "Kind of mark drawn.")
        DefectAnnotationShape shape,
        @Schema(description = "First point x, fraction of image width.")
        BigDecimal x1,
        @Schema(description = "First point y, fraction of image height.")
        BigDecimal y1,
        @Schema(description = "Second point x, fraction of image width.")
        BigDecimal x2,
        @Schema(description = "Second point y, fraction of image height.")
        BigDecimal y2,
        @Schema(description = "Caption printed against the mark. Null where the mark was drawn "
                + "without one.", nullable = true)
        String label,
        @Schema(description = "Position among the photo's marks.")
        int lineOrder,
        @Schema(description = "Employee who drew the mark, resolved from the signed-in user's "
                + "employee record in the current organization. Null where that user has no "
                + "employee record.", nullable = true)
        Long createdById
) {}
