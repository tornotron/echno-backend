package org.tornotron.echno_backend.expense.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "Payload to update an expense. The expense number is immutable and not accepted here.")
public record ExpenseUpdateDto(
        @Schema(description = "Nature of the expense against the project cost.", example = "direct")
        String type,

        @Schema(description = "Spend category.", example = "materials")
        String category,

        @Schema(description = "Lifecycle status of the expense.", example = "approved")
        String status,

        @Schema(description = "What the expense was for.", example = "Cement and steel for Block C slab")
        @NotBlank
        String description,

        @Schema(description = "Expense amount in the given currency.", example = "45000.00")
        @NotNull
        BigDecimal amount,

        @Schema(description = "Currency code for the amount.", example = "INR")
        String currency,

        @Schema(description = "Date the expense was incurred.", example = "2026-08-20")
        LocalDate expenseDate,

        @Schema(description = "How the expense was paid.", example = "Bank Transfer")
        String paymentMethod,

        @Schema(description = "Free-text notes.", example = "Reimbursed to site engineer against bill 2291")
        String notes,

        @Schema(description = "Id of the project this expense belongs to.", example = "3")
        Long projectId,

        @Schema(description = "Id of the vendor the expense was paid to.", example = "12")
        Long vendorId,

        @Schema(description = "Id of the employee who incurred the expense.", example = "9")
        Long employeeId,

        @Schema(description = "Id of the invoice this expense settles.", example = "44")
        Long invoiceId,

        @Schema(description = "Id of the payment that cleared the expense.", example = "51")
        Long paymentId,

        @Schema(description = "Id of the budget head the expense draws down.", example = "7")
        Long budgetId
) {
}
