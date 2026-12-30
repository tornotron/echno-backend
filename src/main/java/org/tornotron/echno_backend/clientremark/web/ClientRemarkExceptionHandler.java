package org.tornotron.echno_backend.clientremark.web;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkOpenException;

/**
 * A write refused because its item has an open client remark: 409, with the remark's id and item so a
 * client can show it. Ordered ahead of the global handler, whose catch-all would otherwise make it a 500.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClientRemarkExceptionHandler {

    /** The code a client matches on, the same on every refused write. */
    public static final String CODE = "CLIENT_REMARK_OPEN";

    @ExceptionHandler(ClientRemarkOpenException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleOpenRemark(ClientRemarkOpenException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setTitle("Client Remark Open");
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("code", CODE);
        pd.setProperty("remarkId", ex.getRemarkId());
        pd.setProperty("itemType", ex.getItemType());
        pd.setProperty("itemId", ex.getItemId());
        return pd;
    }
}
