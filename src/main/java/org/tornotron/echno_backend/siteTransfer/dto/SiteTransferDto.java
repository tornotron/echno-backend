package org.tornotron.echno_backend.siteTransfer.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.siteTransfer.enums.SiteTransferStatus;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "A site transfer of materials between two projects, with resolved names for the projects and storage locations involved.")
@Builder(toBuilder = true)
public record SiteTransferDto(
        @Schema(description = "Id of the site transfer.", example = "31")
        Long id,

        @Schema(description = "Unique transfer document number.", example = "ST-2026-0031")
        String transferNumber,

        @Schema(description = "Date and time the transfer was issued.", example = "2026-01-15T09:30:00")
        LocalDateTime issueDate,

        @Schema(description = "Employee who handed over the materials at the sending project.")
        EmployeeDto sendingPerson,

        @Schema(description = "Id of the sending project.", example = "4")
        Long sendingProjectId,

        @Schema(description = "Name of the sending project.", example = "Riverside Towers Phase 2")
        String sendingProjectName,

        @Schema(description = "Id of the sending storage location, if one was specified.", example = "7")
        Long sendingStorageLocationId,

        @Schema(description = "Name of the sending storage location.", example = "Main Site Store")
        String sendingStorageLocationName,

        @Schema(description = "Id of the receiving project.", example = "9")
        Long receivingProjectId,

        @Schema(description = "Name of the receiving project.", example = "Lakeview Residency Block A")
        String receivingProjectName,

        @Schema(description = "Id of the receiving storage location, if one was specified.", example = "15")
        Long receivingStorageLocationId,

        @Schema(description = "Name of the receiving storage location.", example = "Site B Yard")
        String receivingStorageLocationName,

        @Schema(description = "Current status of the transfer. PENDING means it has left the sending "
                + "site and nothing has been recorded as arriving, so its quantity is in transit; "
                + "PARTIALLY_TRANSFERRED and COMPLETED follow from what the receiving site confirmed; "
                + "CANCELLED means it was abandoned in transit and its stock returned to the sender.",
                example = "PENDING")
        SiteTransferStatus status,

        @Schema(description = "Line items listing each material and quantity being transferred.")
        List<SiteTransferItemDto> items,

        @Schema(description = "Id of the approved reversal request that undid this document. Null while it stands.",
                example = "12", nullable = true)
        Long reversalId
) {
    /** An empty item list is served as null. */
    public SiteTransferDto {
        if (items != null && items.isEmpty()) {
            items = null;
        }
    }
}
