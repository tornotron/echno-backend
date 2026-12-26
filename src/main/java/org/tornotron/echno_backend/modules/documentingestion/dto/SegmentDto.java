package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.tornotron.echno_backend.modules.documentingestion.domain.ClassMethod;
import org.tornotron.echno_backend.modules.documentingestion.domain.Segment;
import org.tornotron.echno_backend.modules.documentingestion.domain.SegmentStatus;
import org.tornotron.echno_backend.modules.documentingestion.domain.UnreadPage;

@Schema(description = "A part of a document holding one class: a page range of a PDF, or a sheet of a workbook.")
public record SegmentDto(
        @Schema(description = "Segment id.")
        UUID id,
        @Schema(description = "Document class.")
        String docClass,
        @Schema(description = "First page, for a PDF.", nullable = true) Integer pageFrom,
        @Schema(description = "Last page, inclusive.", nullable = true) Integer pageTo,
        @Schema(description = "Sheet name, for a workbook.", nullable = true) String sheetName,
        @Schema(description = "PROPOSED until a person confirms it; extraction starts only after", nullable = true)
        SegmentStatus status,
        @Schema(description = "DETERMINISTIC, LLM or PERSON.", nullable = true) ClassMethod method,
        @Schema(description = "What the class was read from, in one sentence", nullable = true) String reason,
        @Schema(description = "Employee id of who confirmed, or null.", nullable = true) Long confirmedBy,
        @Schema(description = "UTC time of confirmation, or null.", nullable = true) LocalDateTime confirmedAt,
        @Schema(description = "Pages of the segment that were not read, with why") List<UnreadPage> unreadPages) {

    public static SegmentDto of(Segment s) {
        return new SegmentDto(s.getId(), s.getDocClass(), s.getPageFrom(), s.getPageTo(), s.getSheetName(),
                s.getStatus() == null && s.isConfirmed() ? SegmentStatus.CONFIRMED : s.getStatus(), s.getMethod(),
                s.getReason(), s.getConfirmedBy(), s.getConfirmedAt(),
                s.getUnreadPages() == null ? List.of() : s.getUnreadPages());
    }
}
