package org.tornotron.echno_backend.siteTransfer.dto;

import lombok.Builder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.tornotron.echno_backend.siteTransfer.enums.SiteTransferStatus;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "Payload to create a site transfer moving materials from a sending project "
        + "to a receiving project. The transfer number is allocated by the server and returned on "
        + "the created transfer; it is not part of this payload. The two sides must differ: a "
        + "transfer naming the same project and the same storage location on both sides moves "
        + "nothing and is refused, while two storage locations inside one project is a real move "
        + "and is accepted.")
@Builder(toBuilder = true)
public record SiteTransferCreationDto(
        @Schema(description = "Date and time the transfer was issued.", example = "2026-01-15T09:30:00")
        @NotNull(message = "issue date is required")
        LocalDateTime issueDate,

        @Schema(description = "Id of the employee handing over the materials at the sending project.", example = "12")
        @NotNull(message = "sending person employee id is required")
        Long sendingPerson,

        @Schema(description = "Id of the project the materials are being sent from.", example = "4")
        @NotNull(message = "sending project ID is required")
        Long sendingProjectId,

        @Schema(description = "Id of the specific storage location within the sending project to draw stock "
                + "from, for example Main Site Store. Must either belong to the sending project or belong to "
                + "no project, which makes it an organisation-level store available from every project. "
                + "Optional; when omitted, stock is validated at the project level instead of a single "
                + "location.", example = "7")
        Long sendingStorageLocationId,

        @Schema(description = "Id of the project the materials are being sent to.", example = "9")
        @NotNull(message = "receiving project ID is required")
        Long receivingProjectId,

        @Schema(description = "Id of the specific storage location within the receiving project to credit the "
                + "materials to, for example Site B Yard. Must either belong to the receiving project or belong "
                + "to no project. When the receiving project is also the sending project this must name a "
                + "different location from the sending one, since a transfer that ends where it started moves "
                + "nothing. Optional.", example = "15")
        Long receivingStorageLocationId,

        /**
         * The state the transfer starts in. Optional, and {@code PENDING} is the only value a caller
         * may ask for: the others all say something happened after the transfer was issued. The
         * server writes {@code COMPLETED} itself for a transfer that stays inside one project, where
         * both inventory legs are posted at creation. See {@code SiteTransferService.createSiteTransfer}.
         */
        @Schema(description = "State the transfer starts in. Optional, and PENDING is the only value "
                + "accepted, so leaving it out is the same as sending PENDING. A transfer between two "
                + "projects is issued PENDING with only its outbound leg posted, and the quantity is "
                + "in transit until somebody at the receiving site records what arrived with POST "
                + "/{id}/receive. A transfer between two storage locations on one project is written "
                + "COMPLETED by the server, because the material never leaves that site's custody and "
                + "both legs are posted at once; that is the server's own finding and cannot be asked "
                + "for here. PARTIALLY_TRANSFERRED and COMPLETED say the receiving site has taken "
                + "delivery and CANCELLED says the stock came back, and each of those now follows from "
                + "a movement rather than from a payload.",
                example = "PENDING", allowableValues = {"PENDING"})
        SiteTransferStatus status,

        @Schema(description = "Line items listing what is being transferred: MATERIAL lines with a "
                + "material and quantity, ASSET lines each naming one asset, or both on one transfer. "
                + "Must contain at least one item. The sending stock check covers the material lines; "
                + "each asset must be at the sending project and storage location and not in transit "
                + "on another transfer.")
        @NotEmpty(message = "items list cannot be empty")
        @Valid
        List<SiteTransferItemDto> items
) {
}
