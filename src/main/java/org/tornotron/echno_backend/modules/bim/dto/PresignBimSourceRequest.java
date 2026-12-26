package org.tornotron.echno_backend.modules.bim.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

@Schema(description = "Declares the IFC about to be uploaded. Creates the next version and returns where to PUT it.")
public record PresignBimSourceRequest(
        @Schema(description = "File name as uploaded.")
        @NotBlank @Size(max = 300) String filename,
        @Schema(description = "MIME type of the file.")
        @Size(max = 100) String contentType,
        @Schema(description = "File size in bytes.")
        @NotNull @Positive Long fileSize
) {}
