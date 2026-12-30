package org.tornotron.echno_backend.chat.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Emoji reactions on a message, grouped by emoji: one entry per distinct emoji carrying the
 * total {@code count} and the {@code employeeIds} of everyone who reacted with it. This is
 * the shape the web {@code ChatReaction} type parses.
 */
@Schema(description = "Reactions of one emoji on a message, with who reacted.")
public record ChatReactionDto(
        @Schema(description = "The emoji reacted with.", example = "👍")
        String emoji,

        @Schema(description = "How many employees reacted with this emoji.", example = "2")
        int count,

        @Schema(description = "Employee ids of everyone who reacted with this emoji.")
        List<Long> employeeIds
) {
    /** A list nobody filled is served as empty. */
    public ChatReactionDto {
        employeeIds = employeeIds == null ? List.of() : employeeIds;
    }
}
