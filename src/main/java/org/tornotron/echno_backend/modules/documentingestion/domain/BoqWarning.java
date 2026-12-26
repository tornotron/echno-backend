package org.tornotron.echno_backend.modules.documentingestion.domain;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Something about a BOQ sheet as a whole that a reviewer should read, such as a section total that
 * does not match its items.
 *
 * @param code Stable code, such as {@code SECTION_TOTAL_MISMATCH}
 * @param message One plain sentence for the review screen
 * @param row The sheet row it is about, or null
 */
@Schema(description = "Something on a BOQ sheet the reviewer should check.")
public record BoqWarning(@Schema(description = "Machine-readable warning code.") String code, @Schema(description = "What to check.") String message, @Schema(description = "Sheet row it applies to.") Integer row) {
}
