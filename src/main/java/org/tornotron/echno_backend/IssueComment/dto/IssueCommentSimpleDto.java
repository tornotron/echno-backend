package org.tornotron.echno_backend.IssueComment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "The short form of an issue comment.")
public record IssueCommentSimpleDto(
        @Schema(description = "Comment id.")
        Long id,

        @Schema(description = "Comment text.")
        String comment,

        @Schema(description = "Employee id of the author.")
        Long authorId,

        @Schema(description = "UTC time the record was created.")
        LocalDateTime createdAt,

        /** Whether the author changed the text after posting it. */
        @Schema(description = "Whether the author changed the text after posting.")
        boolean edited,

        /** When the author last changed the text, or null if they never have. */
        @Schema(description = "UTC time of the last change, or null.")
        LocalDateTime editedAt
) {
}
