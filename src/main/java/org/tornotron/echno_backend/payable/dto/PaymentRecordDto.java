package org.tornotron.echno_backend.payable.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "A payment recorded against a payable.")
public class PaymentRecordDto {

    @Schema(description = "Amount of this payment, in rupees.")
    @NotNull(message = "payment amount is required")
    @Positive(message = "payment amount must be positive")
    private BigDecimal paymentAmount;
}
