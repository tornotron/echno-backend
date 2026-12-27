package org.tornotron.echno_backend.chat.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A compact preview of the message a reply points at, resolved from {@code replyToId} so the
 * web can render the quoted line without a second fetch. The author is carried only as
 * {@code senderId}; the client resolves the employee. The content is trimmed to a snippet.
 */
@Schema(description = "Preview of the message a reply quotes.")
public record ChatMessageReplyDto(
        @Schema(description = "Id of the quoted message.", example = "1198")
        Long id,

        @Schema(description = "Employee id of the quoted message's author.", example = "9")
        Long senderId,

        @Schema(description = "A trimmed snippet of the quoted message body.", example = "Concrete pour on block C is done.")
        String content
) {
}
