package org.tornotron.echno_backend.IssueComment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "A comment on an issue.")
public class IssueCommentDto {
    private Long id;
    private String comment;
    private Long authorId;
    private LocalDateTime createdAt;

    /**
     * Whether the author changed the text after posting it. False on every comment written before
     * the marker existed, which is accurate: none of them could have been edited, because there
     * was no route to edit them with.
     */
    private boolean edited;

    /** When the author last changed the text, or null if they never have. */
    private LocalDateTime editedAt;
}
