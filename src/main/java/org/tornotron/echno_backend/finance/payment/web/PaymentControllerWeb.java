package org.tornotron.echno_backend.finance.payment.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.finance.payment.domain.PaymentStatus;
import org.tornotron.echno_backend.finance.payment.dtos.PaymentDto;
import org.tornotron.echno_backend.finance.payment.dtos.RecordPaymentRequest;
import org.tornotron.echno_backend.finance.payment.service.PaymentService;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@Validated
@RequestMapping("/api/v1/finance/payments/web")
@RequiredArgsConstructor
@Tag(
        name = "Customer Payments",
        description = "Payments received from customers and allocated across their outstanding invoices. "
                + "Recording a payment posts the receipt to the ledger and reduces the balance due on each "
                + "allocated invoice. All endpoints are tenant scoped. Each endpoint needs the finance permission named for its action."
)
public class PaymentControllerWeb {

    private final PaymentService service;

    @PostMapping
    @PreAuthorize("@access.can('finance', 'create')")
    @Operation(
            summary = "Record a customer payment",
            description = "Records a payment received from a customer and allocates it across the invoices "
                    + "named in the request. The allocations must sum to the payment amount. An optional "
                    + "Idempotency-Key header lets a retried request return the original result instead of "
                    + "creating a duplicate payment."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Payment recorded and allocated"),
            @ApiResponse(responseCode = "400", description = "Validation failed, or the allocations do not reconcile with the amount or the invoice balances"),
            @ApiResponse(responseCode = "403", description = "Caller may not create finance records"),
            @ApiResponse(responseCode = "404", description = "A referenced customer, bank account or invoice was not found in the current tenant")
    })
    public ResponseEntity<PaymentDto> record(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody RecordPaymentRequest req
            ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.record(req, idempotencyKey));
    }

    @GetMapping
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "List customer payments",
            description = "Returns a page of customer payments in the current tenant, newest payment date "
                    + "first with the id breaking ties. Each payment carries its invoice allocations with the "
                    + "invoice numbers. The optional invoice, customer, status and date parameters narrow the "
                    + "result and combine with AND; omitting a parameter leaves that dimension unfiltered. "
                    + "Use pageNo and pageSize to page through the results."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of matching payments"),
            @ApiResponse(responseCode = "400", description = "pageNo or pageSize is outside its permitted range, "
                    + "a date is not a valid ISO date, or from is after to"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records")
    })
    public PageResponse<PaymentDto> list(
            @Parameter(description = "Restrict to payments with an allocation to this invoice.")
            @RequestParam(required = false) UUID invoiceId,
            @Parameter(description = "Restrict to payments received from this customer.")
            @RequestParam(required = false) UUID customerId,
            @Parameter(description = "Restrict to POSTED or REVERSED payments.")
            @RequestParam(required = false) PaymentStatus status,
            @Parameter(description = "Earliest payment date, inclusive (yyyy-MM-dd).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "Latest payment date, inclusive (yyyy-MM-dd).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Valid @ParameterObject PageQuery pageQuery) {
        return PageResponse.of(service.findAll(invoiceId, customerId, status, from, to,
                pageQuery.getPageNo(), pageQuery.getPageSize()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "Get a payment by id",
            description = "Returns a single customer payment with its invoice allocations."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Payment found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records"),
            @ApiResponse(responseCode = "404", description = "No payment with the given id in the current tenant")
    })
    public PaymentDto get(@PathVariable UUID id) {
        return service.findById(id);
    }
}
