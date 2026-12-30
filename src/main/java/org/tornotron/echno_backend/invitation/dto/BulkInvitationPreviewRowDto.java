package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "One person read from the uploaded sheet, and whether they can be invited.")
public record BulkInvitationPreviewRowDto(
        @Schema(description = "The row's number in the sheet, from 1, header included.", example = "2")
        int rowNumber,
        @Schema(description = "Name as read, trimmed. Absent when the cell is empty.", nullable = true, example = "Ravi Kumar")
        String name,
        @Schema(description = "Email as read, trimmed and in lower case. Absent when the cell is empty.", nullable = true,
                example = "ravi.kumar@example.com")
        String email,
        @Schema(description = "Designation as read. Absent when the cell is empty.", nullable = true, example = "Site Engineer")
        String designation,
        @Schema(description = "Phone as read, spaces and dashes removed. Absent when the cell is empty.", nullable = true,
                example = "+919847012345")
        String phone,
        @Schema(description = "READY, INVALID, ALREADY_MEMBER or ALREADY_INVITED.")
        BulkInvitationRowStatus status,
        @Schema(description = "What is wrong with the row, or why it is skipped. Empty for a READY row.")
        List<String> errors) {
}
