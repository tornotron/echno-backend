package org.tornotron.echno_backend.indent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.tornotron.echno_backend.indentItem.dto.IndentItemCreationDto;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "Payload to raise a material indent on a project, with its requested items. "
        + "The indent number is allocated by the server and returned on the created indent; it is "
        + "not part of this payload.")
public record IndentCreationDto(
        @Schema(description = "Id of the project the indent is raised for.", example = "3")
        @NotNull(message = "project ID is required")
        Long projectId,

        @Schema(description = "Id of the employee raising the indent.", example = "8")
        @NotNull(message = "createdBy is required(type: Long)")
        Long createdByEmployeeId,

        @Schema(description = "Lifecycle status of the indent.", example = "PENDING")
        @NotBlank(message = "status is required(type: String)")
        String status,

        @Schema(description = "Date the materials are expected on site.", example = "2026-02-05T00:00:00")
        LocalDateTime expectedOn,

        @Schema(description = "Free-text remarks on the indent.", example = "Required before slab pour on 2026-02-08")
        String remarks,

        @Schema(description = "Material items being requested.")
        @Valid
        List<IndentItemCreationDto> items
) {
}
