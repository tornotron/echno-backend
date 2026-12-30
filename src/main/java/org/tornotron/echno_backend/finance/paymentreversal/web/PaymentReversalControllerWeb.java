package org.tornotron.echno_backend.finance.paymentreversal.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalStatus;
import org.tornotron.echno_backend.finance.paymentreversal.PaymentReversalType;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.PaymentReversalDto;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.PaymentReversalRejectionRequest;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.RequestPaymentReversalRequest;
import org.tornotron.echno_backend.finance.paymentreversal.service.PaymentReversalService;

import java.util.UUID;

@RestController
@Validated
@RequestMapping("/api/v1/finance/payment-reversals/web")
@Tag(
        name = "Payment Reversals",
        description = "Requests to reverse a posted payment, and the approvals taken on them. A payment is never "
                + "deleted: someone holding payment-reversals:create asks for it to be reversed, a holder of "
                + "payment-reversals:approve approves or rejects the request, and on approval the payment is "
                + "reversed in one transaction. A customer receipt has its journal countered with an entry dated "
                + "today, its allocations taken off each invoice so their paid amounts and statuses return to what "
                + "they were, and is marked REVERSED. A construction payment voucher is marked REVERSED. A "
                + "contractor bill payment gives its amount back to the bill's payable. A request whose payment "
                + "touches more than one bill needs a second approval from a holder of "
                + "payment-reversals:approve-multi-bill, a permission each organization gives to the role it "
                + "chooses. The requester can approve neither stage, and the second approver cannot be the first. "
                + "A payment on a project is reached through its project; a customer receipt, which sits on no "
                + "project, only through a grant across the organization."
)
public class PaymentReversalControllerWeb {

    private final PaymentReversalService service;

    public PaymentReversalControllerWeb(PaymentReversalService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'create')")
    @Operation(
            summary = "Request the reversal of a posted payment",
            description = "Raises a pending reversal request on the named customer receipt, construction payment "
                    + "voucher or contractor bill payment. The requester is taken from the session and needs "
                    + "payment-reversals:create on the payment's project, or across the organization for a customer "
                    + "receipt. Refused at once, with the reason, when the payment is not posted, is already "
                    + "reversed, or already has an open request."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Reversal request raised"),
            @ApiResponse(responseCode = "400", description = "The payment cannot be reversed, a request is already open, or a field failed validation"),
            @ApiResponse(responseCode = "403", description = "Caller may not request a reversal of this payment"),
            @ApiResponse(responseCode = "404", description = "No such payment in this organization")
    })
    public ResponseEntity<PaymentReversalDto> requestReversal(@Valid @RequestBody RequestPaymentReversalRequest request) {
        return new ResponseEntity<>(service.request(request), HttpStatus.CREATED);
    }

    @GetMapping
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'read')")
    @Operation(
            summary = "List payment reversal requests, paginated",
            description = "Returns a page of the reversal requests the caller may read, most recently raised first, "
                    + "optionally narrowed to one status, one kind of payment or one payment. PENDING is the first "
                    + "approvers' queue and AWAITING_SECOND_APPROVAL the second approvers'. A reader limited to some "
                    + "projects sees the requests on those projects only."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of reversal requests returned"),
            @ApiResponse(responseCode = "403", description = "Caller may not read payment reversals")
    })
    public ResponseEntity<PageResponse<PaymentReversalDto>> listReversals(
            @Valid @ParameterObject PageQuery pageQuery,
            @RequestParam(required = false) PaymentReversalStatus status,
            @Parameter(description = "Only requests on this kind of payment.")
            @RequestParam(required = false) PaymentReversalType paymentType,
            @RequestParam(required = false) UUID paymentId) {
        return new ResponseEntity<>(PageResponse.of(service.list(pageQuery.getPageNo(), pageQuery.getPageSize(),
                status, paymentType, paymentId)), HttpStatus.OK);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'read')")
    @Operation(summary = "Get a payment reversal request by id",
            description = "Returns the request, with the names of the people on it, if the caller may read "
                    + "reversals of its payment.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reversal request found"),
            @ApiResponse(responseCode = "403", description = "Caller may not read payment reversals"),
            @ApiResponse(responseCode = "404", description = "No reversal request with the given id that the caller may read")
    })
    public ResponseEntity<PaymentReversalDto> getReversal(@PathVariable UUID id) {
        return new ResponseEntity<>(service.getById(id), HttpStatus.OK);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'approve')")
    @Operation(
            summary = "Approve a payment reversal request",
            description = "The first approval. A payment touching one bill is reversed here, in one transaction. "
                    + "A payment touching several bills is moved to AWAITING_SECOND_APPROVAL and waits for the "
                    + "second approval. The requester cannot approve their own request. Repeating the call on a "
                    + "request it already executed, or already approved once, returns the request unchanged."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reversal approved, and executed or held for the second approval"),
            @ApiResponse(responseCode = "400", description = "The request is decided or waiting for its second approval, is being approved by its requester, or the payment can no longer be reversed"),
            @ApiResponse(responseCode = "403", description = "Caller may not approve reversals of this payment"),
            @ApiResponse(responseCode = "404", description = "No reversal request with the given id")
    })
    public ResponseEntity<PaymentReversalDto> approveReversal(@PathVariable UUID id) {
        return new ResponseEntity<>(service.approve(id), HttpStatus.OK);
    }

    @PostMapping("/{id}/second-approval")
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'approve-multi-bill')")
    @Operation(
            summary = "Give the second approval and execute the reversal",
            description = "For a request whose payment touches more than one bill, after its first approval. Needs "
                    + "payment-reversals:approve-multi-bill, and has to come from someone other than the requester and "
                    + "the first approver. Executes the reversal in one transaction. Repeating the call on a request "
                    + "already executed returns it unchanged."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reversal executed"),
            @ApiResponse(responseCode = "400", description = "The request is not waiting for a second approval, the caller requested it or gave the first approval, or the payment can no longer be reversed"),
            @ApiResponse(responseCode = "403", description = "Caller may not give the second approval"),
            @ApiResponse(responseCode = "404", description = "No reversal request with the given id")
    })
    public ResponseEntity<PaymentReversalDto> secondApproval(@PathVariable UUID id) {
        return new ResponseEntity<>(service.secondApprove(id), HttpStatus.OK);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'approve') or @access.canOnAnyProject('payment-reversals', 'approve-multi-bill')")
    @Operation(
            summary = "Reject a payment reversal request, recording why",
            description = "Refuses an open request and keeps the refusal and its reason. Nothing moves. A pending "
                    + "request is rejected by a holder of payment-reversals:approve, one waiting for its second "
                    + "approval by a holder of payment-reversals:approve-multi-bill. The reason is required."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reversal request rejected"),
            @ApiResponse(responseCode = "400", description = "No reason was given, or the request is not open"),
            @ApiResponse(responseCode = "403", description = "Caller may not decide this request at its stage"),
            @ApiResponse(responseCode = "404", description = "No reversal request with the given id")
    })
    public ResponseEntity<PaymentReversalDto> rejectReversal(@PathVariable UUID id,
                                                             @Valid @RequestBody PaymentReversalRejectionRequest request) {
        return new ResponseEntity<>(service.reject(id, request.reason()), HttpStatus.OK);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("@access.canOnAnyProject('payment-reversals', 'create')")
    @Operation(
            summary = "Withdraw an open payment reversal request",
            description = "Only the requester may withdraw their own request, and only while it is open. The "
                    + "withdrawn row stays on the record."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reversal request withdrawn"),
            @ApiResponse(responseCode = "400", description = "The request is not open"),
            @ApiResponse(responseCode = "403", description = "Caller did not raise the request"),
            @ApiResponse(responseCode = "404", description = "No reversal request with the given id")
    })
    public ResponseEntity<PaymentReversalDto> cancelReversal(@PathVariable UUID id) {
        return new ResponseEntity<>(service.cancel(id), HttpStatus.OK);
    }
}
