package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Photos uploaded through {@code POST /inspections/{id}/photos/presign}, to add to one check point
 * or one defect (#1156).
 */
@Schema(description = "Storage keys returned by the photo presign call, once each file has been PUT "
        + "to its upload URL.")
public record InspectionPhotosRequest(
        @Schema(description = "The key of each uploaded photo, as the presign response returned it.")
        @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 500) String> keys,
        @Schema(description = "Optional. The inspection's version as the client last read it; when sent "
                + "and no longer current the save is refused with 409.", nullable = true, example = "3")
        Long version
) {}
