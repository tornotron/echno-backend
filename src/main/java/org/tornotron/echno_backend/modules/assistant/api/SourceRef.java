package org.tornotron.echno_backend.modules.assistant.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Where a piece of evidence came from, so a user can open it: a record in the system, or a place in
 * an uploaded document.
 *
 * @param type      what kind of thing it is, for example {@code project-attendance} or {@code attachment}
 * @param id        its identifier within that type
 * @param page      the page in a document, or null
 * @param charStart where in the page's text the cited passage starts, or null
 * @param charEnd   where it ends, or null
 */
@Schema(description = "Where a piece of evidence can be opened.")
public record SourceRef(
        @Schema(description = "Kind of referenced item.")
        String type,
        @Schema(description = "Id of the referenced item.")
        String id,
        @Schema(nullable = true, description = "Page number in a document, or null for entity records.") Integer page,
        @Schema(nullable = true, description = "Start character offset on the page, or null for entity records.") Integer charStart,
        @Schema(nullable = true, description = "End character offset on the page, or null for entity records.") Integer charEnd
) {

    public SourceRef {
        if (type == null || type.isBlank() || id == null || id.isBlank()) {
            throw new IllegalArgumentException("A source needs a type and an id");
        }
        if ((charStart != null && charStart < 0) || (charEnd != null && charEnd < 0)) {
            throw new IllegalArgumentException("Character offsets cannot be negative");
        }
        if (charStart != null && charEnd != null && charEnd < charStart) {
            throw new IllegalArgumentException("charEnd cannot be less than charStart");
        }
    }

    /** A record in the system. */
    public static SourceRef entity(String type, String id) {
        return new SourceRef(type, id, null, null, null);
    }

    /** A passage of an uploaded document. */
    public static SourceRef document(long attachmentId, Integer page, Integer charStart, Integer charEnd) {
        return new SourceRef("attachment", Long.toString(attachmentId), page, charStart, charEnd);
    }
}
