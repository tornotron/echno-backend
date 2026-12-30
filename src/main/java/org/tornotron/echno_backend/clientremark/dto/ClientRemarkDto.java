package org.tornotron.echno_backend.clientremark.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;

@Schema(description = "A remark a client or owner left on an item they can see, and how it was resolved.")
public record ClientRemarkDto(
        @Schema(description = "Id of the remark.", example = "5f0c2b1e-8d3a-4c7b-9e1f-2a3b4c5d6e7f")
        UUID id,

        @Schema(description = "The kind of item the remark is about.", example = "TASK")
        ClientRemarkItemType itemType,

        @Schema(description = "Id of the item: a number for a task, a UUID for an inspection or a bill.",
                example = "42")
        String itemId,

        @Schema(description = "The item's name as it was when the remark was left.", example = "Pour the slab")
        String itemLabel,

        @Schema(description = "Project the item sits on.", example = "12")
        Long projectId,

        @Schema(description = "What the client asked to be addressed.",
                example = "The slab level looks lower than the drawing on grid C.")
        String body,

        @Schema(description = "Where the remark stands. An open remark holds its item while the organization's "
                + "setting says so.", example = "OPEN")
        ClientRemarkStatus status,

        @Schema(description = "Employee id of the client who left the remark.", example = "31")
        Long authorId,

        @Schema(description = "Display name of the author.", example = "Priya Menon")
        String authorName,

        @Schema(description = "Employee id of the person the remark went to. Null when nobody could be named.",
                example = "7", nullable = true)
        Long routedToId,

        @Schema(description = "Display name of that person. Null when nobody could be named.", example = "Ravi Kumar",
                nullable = true)
        String routedToName,

        @Schema(description = "Whether the remark went to the caller.", example = "true")
        boolean routedToMe,

        @Schema(description = "How the remark was addressed. Null while it is open.",
                example = "Level corrected and rechecked on 2 Jan.", nullable = true)
        String resolutionNote,

        @Schema(description = "Employee id of whoever resolved it. Null while it is open.", example = "7",
                nullable = true)
        Long resolvedById,

        @Schema(description = "Display name of whoever resolved it. Null while it is open.", example = "Ravi Kumar",
                nullable = true)
        String resolvedByName,

        @Schema(description = "When it was resolved. Null while it is open.", example = "2027-01-02T16:30:00",
                nullable = true)
        LocalDateTime resolvedAt,

        @Schema(description = "When the remark was left.", example = "2026-12-30T10:15:00")
        LocalDateTime createdAt
) {
}
