package org.tornotron.echno_backend.modules.vision.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.tornotron.echno_backend.modules.vision.domain.CvModelFamily;
import org.tornotron.echno_backend.modules.vision.domain.CvModelTask;

@Schema(description = "A model family with its versions, oldest first.")
public record CvModelDto(
        @Schema(description = "Name producers send as modelName.")
        String key,
        @Schema(description = "Display name.")
        String name,
        @Schema(description = "DETECT or SEGMENT.")
        CvModelTask task,
        @Schema(description = "SAFETY, DEFECT, OBJECT or PROGRESS.")
        CvModelFamily family,
        @Schema(description = "Versions, oldest first.")
        List<CvModelVersionDto> versions
) {}
