package org.tornotron.echno_backend.organization.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How an organization's document numbers are written, as its admin screen reads them.
 *
 * @param organizationId       The organization the settings belong to.
 * @param prefix               The prefix every new document number opens with.
 * @param includeMonth         Whether the document date's month goes between sequence and year.
 * @param exampleNumber        What a purchase order raised today would look like under these settings.
 * @param exampleInvoiceNumber What a GST invoice raised today would look like under these settings.
 */
@Schema(description = "An organization's document numbering settings")
public record DocumentNumberingDto(
        @Schema(description = "The organization the settings belong to") Long organizationId,
        @Schema(description = "Prefix every new document number opens with, 2 to 5 uppercase letters or digits",
                example = "SCH") String prefix,
        @Schema(description = "True when the document date's month goes between the sequence and the year")
        boolean includeMonth,
        @Schema(description = "A purchase order number under these settings, dated today",
                example = "SCH-PO-0042/2027") String exampleNumber,
        @Schema(description = "A GST invoice number under these settings, dated today; never longer than 16 characters",
                example = "SCH/0123/2027") String exampleInvoiceNumber) {
}
