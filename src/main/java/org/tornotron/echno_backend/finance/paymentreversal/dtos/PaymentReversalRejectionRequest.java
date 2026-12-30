package org.tornotron.echno_backend.finance.paymentreversal.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why an approver refused a payment reversal. Required; 500 characters is the width of the note column. */
@Schema(description = "Payload to reject a payment reversal request, carrying the reason it was refused.")
public record PaymentReversalRejectionRequest(
        @Schema(description = "Why the reversal is being refused. Required.",
                example = "The receipt is correct; the invoice was raised for the wrong amount")
        @NotBlank @Size(max = 500) String reason
) {}
