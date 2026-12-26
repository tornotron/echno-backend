package org.tornotron.echno_backend.payable.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

@Schema(description = "A payment recorded against a payable.")
public record PaymentRecordDto(
        @Schema(description = "Amount of this payment, in rupees.")
        @NotNull(message = "payment amount is required")
        @Positive(message = "payment amount must be positive")
        BigDecimal paymentAmount
) {
}
