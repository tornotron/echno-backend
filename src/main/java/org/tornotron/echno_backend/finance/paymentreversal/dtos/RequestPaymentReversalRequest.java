package org.tornotron.echno_backend.finance.paymentreversal.dtos;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;

import java.util.UUID;

/**
 * Asks for a posted payment to be reversed. The requester is taken from the session. The reason is
 * required, and kept to 400 characters so it also fits the description of the countering journal
 * entry.
 */
@Schema(description = "Payload to request the reversal of a posted payment.")
public record RequestPaymentReversalRequest(
        @Schema(description = "The kind of payment to reverse.", example = "CUSTOMER_RECEIPT")
        @NotNull PaymentReversalType paymentType,

        @Schema(description = "Id of that payment.", example = "7c9e6679-7425-40de-944b-e07fc1f90ae7")
        @NotNull UUID paymentId,

        @Schema(description = "Why it should be reversed. Required.", example = "Cheque returned unpaid by the bank")
        @NotBlank @Size(max = 400) String reason
) {}
