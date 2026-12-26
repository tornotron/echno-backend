package org.tornotron.echno_backend.modules.workprogress.billing.payment.web;

import java.time.LocalDateTime;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer.PaymentAuthorizerChangedException;

/**
 * Ordered ahead of the global handler, whose catch-all would otherwise answer a refused signature
 * as a 500. The body is RFC 7807 with the legacy {@code message} key the clients read.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class BillPaymentExceptionHandler {

    /**
     * A signature that began under an authorizer the project no longer names (#1211). The client
     * reloads the payment, which says who holds the authority now.
     */
    @ExceptionHandler(PaymentAuthorizerChangedException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleAuthorizerChanged(PaymentAuthorizerChangedException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setTitle("Payment Authorizer Changed");
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("timestamp", LocalDateTime.now());
        pd.setProperty("currentAuthorizer", ex.getCurrentAuthorizer());
        return pd;
    }
}
