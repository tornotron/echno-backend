package org.tornotron.echno_backend.wbs.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.wbs.enums.WbsStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A WBS element with its resolved parent, creator and, on tree responses, nested children.")
@Builder(toBuilder = true)
public record WbsElementDto(
        @Schema(description = "Unique id of the WBS element.", example = "42")
        Long id,

        @Schema(description = "Project-unique code identifying this element's position in the WBS hierarchy.", example = "1.2.3")
        String wbsCode,

        @Schema(description = "Name of the WBS element.", example = "RCC Column Casting - Block A")
        String title,

        @Schema(description = "Free-text description of the scope of work.", example = "Column casting for grid lines A1 to A6, M25 grade concrete")
        String description,

        @Schema(description = "Depth of this element in the WBS tree, with 0 for a root element.", example = "2")
        Integer level,

        @Schema(description = "Display order among sibling elements.", example = "1")
        Integer sortOrder,

        @Schema(description = "Current status of the element.", example = "IN_PROGRESS")
        WbsStatus status,

        @Schema(description = "Planned start date.", example = "2026-01-15")
        LocalDate startDate,

        @Schema(description = "Planned end date.", example = "2026-02-28")
        LocalDate endDate,

        @Schema(description = "Actual start date recorded on site.", example = "2026-01-18")
        LocalDate actualStartDate,

        @Schema(description = "Actual end date recorded on site.", example = "2026-03-02")
        LocalDate actualEndDate,

        @Schema(description = "Budgeted cost for this element, in the project's base currency.", example = "850000.00")
        BigDecimal budgetedCost,

        @Schema(description = "Actual cost incurred for this element, summed from its descendants if it is not a leaf.", example = "612340.50")
        BigDecimal actualCost,

        @Schema(description = "Completion percentage, from 0 to 100, weighted from children if this element is not a leaf.", example = "62.5")
        Double progress,

        @Schema(description = "Relative weight of this element among its siblings, used to roll up progress to the parent.", example = "1.5")
        Double weight,

        @Schema(description = "Whether this element has no children.", example = "false")
        Boolean isLeaf,

        @Schema(description = "Id of the project this element belongs to.", example = "7")
        Long projectId,

        @Schema(description = "Name of the project this element belongs to.", example = "Riverside Towers Phase 2")
        String projectName,

        @Schema(description = "Id of the parent WBS element, or null for a root element.", example = "12", nullable = true)
        Long parentId,

        @Schema(description = "wbsCode of the parent WBS element, or null for a root element.", example = "1.2", nullable = true)
        String parentWbsCode,

        @Schema(description = "Employee who created this element.")
        EmployeeDto createdBy,

        @Schema(description = "Timestamp the element was created.", example = "2026-01-10T09:30:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp the element was last updated.", example = "2026-02-05T14:12:00")
        LocalDateTime updatedAt,

        @Schema(description = "Child elements, present on tree responses; empty or null on other reads.", nullable = true)
        List<WbsElementDto> children,

        @Schema(description = "Revised finish date once the activity is known to be late; the planned endDate is unchanged.", example = "2026-03-10", nullable = true)
        LocalDate forecastEndDate,

        @Schema(description = "Whether the element is a milestone: planned start equals planned finish.", example = "false")
        Boolean isMilestone,

        @Schema(description = "Id of the employee who owns this activity.", example = "14", nullable = true)
        Long responsibleEmployeeId,

        @Schema(description = "Name of the employee who owns this activity. Filled on schedule reads.", example = "Ravi Kumar", nullable = true)
        String responsibleEmployeeName,

        @Schema(description = "Id of the sub-contract whose contractor executes this activity.", example = "3", nullable = true)
        Long responsibleSubContractId,

        @Schema(description = "Name of that sub-contract's contractor. Filled on schedule reads.", example = "Sree Builders", nullable = true)
        String responsibleSubContractorName,

        @Schema(description = "Schedule ID naming this activity in predecessor and successor links, unique within the project.", example = "A010", nullable = true)
        String scheduleId,

        @Schema(description = "Work package carrying the cost, such as OC (owner's cost) or P1 (a sub-contract package).", example = "OC", nullable = true)
        String workPackage,

        @Schema(description = "Who does the work, as written on the client's WBS.", example = "Designer", nullable = true)
        String doneBy,

        @Schema(description = "Days the finish is behind the planned endDate: the actual finish for a finished activity, otherwise the later of the forecast finish and today once the planned finish has passed. Zero when on time, null when there is no planned endDate.", example = "6", nullable = true)
        Integer delayDays
) {
}
