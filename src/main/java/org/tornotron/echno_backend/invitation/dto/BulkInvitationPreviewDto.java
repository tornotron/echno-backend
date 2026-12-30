package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "An uploaded list of people read row by row, before anything is sent.")
public record BulkInvitationPreviewDto(
        @Schema(description = "The sheet the people were read from. Absent for a CSV, or when the file could not be read.",
                nullable = true, example = "Employees")
        String sheetName,
        @Schema(description = "Every person listed, in sheet order.")
        List<BulkInvitationPreviewRowDto> rows,
        @Schema(description = "Why the file as a whole could not be used, such as a missing header or more than the "
                + "row limit. When present, rows is empty and nothing can be sent.")
        List<String> fileErrors,
        @Schema(description = "Rows a confirm would invite.", example = "42")
        int readyCount,
        @Schema(description = "Rows with a problem to fix.", example = "3")
        int invalidCount,
        @Schema(description = "Rows skipped because the person is already an employee here or already has an open invitation.",
                example = "1")
        int skippedCount,
        @Schema(description = "The most people one upload may list.", example = "500")
        int maxRows) {
}
