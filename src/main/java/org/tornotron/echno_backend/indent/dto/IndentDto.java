package org.tornotron.echno_backend.indent.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.indentItem.dto.IndentItemDto;
import org.tornotron.echno_backend.indent.enums.IndentStatus;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A material indent with its creator, project and requested items.")
@Builder(toBuilder = true)
public record IndentDto(
        @Schema(description = "Indent id.", example = "42")
        Long id,

        @Schema(description = "Indent number.", example = "IND-2026-0015")
        String indentNumber,

        @Schema(description = "Timestamp the indent was created.", example = "2026-01-15T09:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Employee who raised the indent.")
        EmployeeDto createdBy,

        @Schema(description = "Id of the project the indent is raised for.", example = "3")
        Long projectId,

        @Schema(description = "Name of the project.", example = "Riverside Towers Phase 2")
        String projectName,

        @Schema(description = "Current lifecycle status of the indent.", example = "PENDING")
        IndentStatus status,

        @Schema(description = "Date the materials are expected on site.", example = "2026-02-05T00:00:00")
        LocalDateTime expectedOn,

        @Schema(description = "Free-text remarks on the indent.", example = "Required before slab pour on 2026-02-08")
        String remarks,

        @Schema(description = "Requested items on the indent.")
        List<IndentItemDto> items
) {
    /** An indent with no lines is served with an empty list. */
    public IndentDto {
        if (items == null) {
            items = List.of();
        }
    }
}
