package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.tornotron.echno_backend.modules.bim.BimVersionStatus;

@Schema(description = "One uploaded IFC of a model and how far its import got.")
public record BimModelVersionDto(
        @Schema(description = "Version id.")
        UUID id,
        @Schema(description = "Id of the BIM model.")
        UUID modelId,
        @Schema(description = "Version number within the model, from 1.")
        int versionNumber,
        @Schema(description = "UPLOADED, QUEUED, PROCESSING, INGESTING, READY or FAILED.")
        BimVersionStatus status,
        @Schema(description = "Name of the uploaded IFC.")
        String sourceFilename,
        @Schema(description = "IFC size in bytes.")
        Long sourceSizeBytes,
        @Schema(description = "IFC schema of the file, for example IFC4.")
        String ifcSchema,
        @Schema(description = "Elements imported, once ready.")
        Integer elementCount,
        @Schema(description = "Storeys found, once ready.")
        Integer storeyCount,
        @Schema(description = "model-meta.json as the worker wrote it: units, site placement, true north, storeys.")
        Map<String, Object> meta,
        @Schema(description = "Whether a site structure proposal exists.")
        boolean hierarchyProposed,
        @Schema(description = "UTC time the site structure was confirmed, or null.")
        LocalDateTime hierarchyConfirmedAt,
        @Schema(description = "Why the import failed, or null.")
        String error,
        @Schema(description = "UTC time the import finished, or null.")
        LocalDateTime importedAt,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt
) {}
