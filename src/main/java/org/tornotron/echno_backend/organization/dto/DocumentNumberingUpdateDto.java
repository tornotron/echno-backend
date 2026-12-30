package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberPrefix;

/**
 * The body of a document numbering update. Both values are required, so a retried request sets
 * the same state again.
 *
 * @param prefix       The prefix for new document numbers.
 * @param includeMonth Whether new document numbers carry the month.
 */
@Schema(description = "Sets an organization's document numbering")
public record DocumentNumberingUpdateDto(
        @NotNull
        @Pattern(regexp = DocumentNumberPrefix.REGEX, message = "must be 2 to 5 uppercase letters or digits")
        @Schema(description = "Prefix for new document numbers, 2 to 5 uppercase letters or digits",
                example = "SCH", pattern = DocumentNumberPrefix.REGEX)
        String prefix,
        @NotNull
        @Schema(description = "True to put the document date's month between the sequence and the year")
        Boolean includeMonth) {
}
