package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.inspections.RegionOrigin;
import org.tornotron.echno_backend.modules.inspections.api.RegionShape;

@Schema(description = "A box or polygon on one image, as fractions of the image in [0, 1]. A reviewer's "
        + "correction is a new row that supersedes the producer's; the producer's row is retired, never edited.")
public record ObservationRegionDto(
        @Schema(description = "Region id.")
        UUID id,
        @Schema(description = "Image the region is drawn on.")
        Long attachmentId,
        @Schema(description = "BOX or POLYGON.")
        RegionShape shape,
        @Schema(description = "[x1, y1, x2, y2]; the bounding box for a polygon.")
        List<BigDecimal> box,
        @Schema(description = "POLYGON only: open vertex list [[x, y], ...].", nullable = true)
        List<List<BigDecimal>> points,
        @Schema(description = "Image width in pixels, or null.", nullable = true) Integer imageWidth,
        @Schema(description = "Image height in pixels, or null.", nullable = true) Integer imageHeight,
        @Schema(description = "Detection class.")
        String classKey,
        @Schema(description = "Producer score in [0, 1]; null for a region a person drew.", nullable = true)
        BigDecimal score,
        @Schema(description = "Who drew it.")
        RegionOrigin origin,
        @Schema(description = "The region this one corrects.", nullable = true)
        UUID supersedesId,
        @Schema(description = "Set when a review replaced or removed the region. Retired rows are returned "
                + "only on request.", nullable = true)
        LocalDateTime retiredAt,
        @Schema(description = "Who replaced or removed it, or null.", nullable = true) Long retiredById,
        @Schema(description = "Position among the regions.")
        int lineOrder,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "Employee who drew it; null for a producer's region.", nullable = true)
        Long createdById
) {}
