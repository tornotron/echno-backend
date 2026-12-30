package org.tornotron.echno_backend.wbs.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "Payload to create a WBS element under a project, optionally nested under a "
        + "parent element.")
@Builder(toBuilder = true)
public record WbsElementCreationDto(
        @Schema(description = "Project-unique code identifying this element's position in the WBS hierarchy.", example = "1.2.3")
        @NotBlank(message = "wbsCode is required")
        @Size(max = 50, message = "wbsCode must not exceed 50 characters")
        String wbsCode,

        @Schema(description = "Name of the WBS element.", example = "RCC Column Casting - Block A")
        @NotBlank(message = "title is required")
        @Size(max = 255, message = "title must not exceed 255 characters")
        String title,

        @Schema(description = "Free-text description of the scope of work covered by this element.", example = "Column casting for grid lines A1 to A6, M25 grade concrete")
        String description,

        @Schema(description = "Id of the parent WBS element to nest this element under. Omit to create a root element.", example = "12")
        Long parentId,

        @Schema(description = "Display order among sibling elements. Defaults to 0 when omitted.", example = "1")
        Integer sortOrder,

        @Schema(description = "Initial status of the element. See WbsStatus for the allowed values.", example = "NOT_STARTED")
        String status,

        @Schema(description = "Planned start date.", example = "2026-01-15")
        LocalDate startDate,

        @Schema(description = "Planned end date.", example = "2026-02-28")
        LocalDate endDate,

        @Schema(description = "Budgeted cost for this element, in the project's base currency.", example = "850000.00")
        BigDecimal budgetedCost,

        @Schema(description = "Relative weight of this element among its siblings, used to roll up progress to the parent.", example = "1.5")
        Double weight,

        @Schema(description = "Id of the employee creating this element.", example = "5")
        Long createdBy,

        @Schema(description = "Whether the element is a milestone: a schedule point whose planned start equals its planned finish. Defaults to false.", example = "false")
        Boolean isMilestone,

        @Schema(description = "Id of the employee who owns this activity, in this organization.", example = "14", nullable = true)
        Long responsibleEmployeeId,

        @Schema(description = "Schedule ID that names this activity in predecessor and successor links. Unique within the project when given; blank means none.", example = "A010", nullable = true)
        @Size(max = 50, message = "scheduleId must not exceed 50 characters")
        String scheduleId,

        @Schema(description = "Work package carrying the cost, such as OC (owner's cost) or P1 (a sub-contract package). Blank means none.", example = "OC", nullable = true)
        @Size(max = 50, message = "workPackage must not exceed 50 characters")
        String workPackage,

        @Schema(description = "Who does the work, as written on the client's WBS, such as Owner or Designer. Blank means none.", example = "Designer", nullable = true)
        @Size(max = 255, message = "doneBy must not exceed 255 characters")
        String doneBy,

        @Schema(description = "Id of the sub-contract whose contractor executes this activity. It must be in this organization and, when the sub-contract names a project, in this project.", example = "3", nullable = true)
        Long responsibleSubContractId
) {
}
