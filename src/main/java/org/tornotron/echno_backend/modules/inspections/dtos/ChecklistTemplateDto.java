package org.tornotron.echno_backend.modules.inspections.dtos;

import io.swagger.v3.oas.annotations.media.Schema;

import org.tornotron.echno_backend.project.enums.ProjectType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "An organization's checklist template for one trade, with its check points.")
public record ChecklistTemplateDto(
        @Schema(description = "Template id.")
        UUID id,
        @Schema(description = "Slug of the trade: the same string the enum always put on the wire for the "
                + "sixteen shipped trades, or the code of an org-defined trade.", example = "reinforcement")
        String trade,
        @Schema(description = "Id of the organization's trade row.")
        UUID tradeId,
        @Schema(description = "Display name of the trade.")
        String tradeName,
        @Schema(description = "Group code of the trade.") String tradeGroup,
        @Schema(description = "Template name.")
        String name,
        @Schema(description = "What the template covers. Null where none was recorded, including "
                + "on a template adopted from a starter checklist that carried none.",
                nullable = true)
        String description,
        @Schema(description = "Element type codes the template suits; null means any.", nullable = true)
        List<String> applicableElementTypes,
        @Schema(description = "Project types the template suits; null means any.", nullable = true)
        List<ProjectType> applicableProjectTypes,
        @Schema(description = "False once the template is retired.")
        boolean active,
        @Schema(description = "Revision number of the template.")
        int version,
        @Schema(description = "Check points in order.")
        List<ChecklistTemplateItemDto> items,
        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,
        @Schema(description = "UTC time of the last change.")
        LocalDateTime updatedAt
) {}
