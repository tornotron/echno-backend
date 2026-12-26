package org.tornotron.echno_backend.IssueComment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "A comment on an issue.")
public class IssueCommentDto {
    @Schema(description = "Comment id.")
    private Long id;
    @Schema(description = "Comment text.")
    private String comment;
    @Schema(description = "Employee id of the author.")
    private Long authorId;
    @Schema(description = "UTC time the record was created.")
    private LocalDateTime createdAt;

    /**
     * Whether the author changed the text after posting it. False on every comment written before
     * the marker existed, which is accurate: none of them could have been edited, because there
     * was no route to edit them with.
     */
    @Schema(description = "Whether the author changed the text after posting.")
    private boolean edited;

    /** When the author last changed the text, or null if they never have. */
    @Schema(description = "UTC time of the last change, or null.")
    private LocalDateTime editedAt;
}
