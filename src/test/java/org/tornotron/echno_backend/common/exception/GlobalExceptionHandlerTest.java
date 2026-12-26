package org.tornotron.echno_backend.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.expression.Expression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authorization.ExpressionAuthorizationDecision;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.tornotron.echno_backend.indent.enums.IndentStatus;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the RFC 7807 problem responses. These pin both the standard
 * fields (status/title/detail) and the legacy keys the echno-core client still
 * reads (message, details, and the validation errors map), so the error contract
 * stays stable as the body moves to ProblemDetail.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private WebRequest requestWithPath(String path) {
        WebRequest request = mock(WebRequest.class);
        when(request.getDescription(false)).thenReturn(path);
        return request;
    }

    @Test
    void resourceNotFound_isA404ProblemCarryingMessageAndDetails() {
        WebRequest request = requestWithPath("uri=/api/v1/employees/9");
        ProblemDetail pd = handler.handleResourceNotFoundException(
                new ResourceNotFoundException("Employee 9 not found"), request);

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(pd.getTitle()).isEqualTo("Resource Not Found");
        assertThat(pd.getDetail()).isEqualTo("Employee 9 not found");
        // Legacy keys the client reads.
        assertThat(pd.getProperties()).containsEntry("message", "Employee 9 not found");
        assertThat(pd.getProperties()).containsEntry("details", "uri=/api/v1/employees/9");
        assertThat(pd.getProperties()).containsKey("timestamp");
    }

    @Test
    void tenantAccessDenied_usesFixedMessageNotTheException() {
        ProblemDetail pd = handler.handleTenantAccessDeniedException(
                new TenantAccessDeniedException("internal detail that must not leak"),
                requestWithPath("uri=/api/v1/projects"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(pd.getTitle()).isEqualTo("Access Denied");
        assertThat(pd.getDetail()).isEqualTo("Access to this resource is not permitted for your organization");
        assertThat(pd.getProperties())
                .containsEntry("message", "Access to this resource is not permitted for your organization");
    }

    @Test
    void unmappedPath_isA404ProblemWithoutTheInternalMessage() {
        ProblemDetail pd = handler.handleNoHandler(
                new NoResourceFoundException(HttpMethod.POST, "api/v1/billing/webhooks/other"),
                requestWithPath("uri=/api/v1/billing/webhooks/other"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(pd.getTitle()).isEqualTo("Not Found");
        assertThat(pd.getDetail()).isEqualTo("No resource at this path");
        assertThat(pd.getProperties()).containsEntry("message", "No resource at this path");
    }

    @Test
    void invalidRequest_isA400Problem() {
        ProblemDetail pd = handler.handleInvalidRequestException(
                new InvalidRequestException("Payment amount must be greater than zero"),
                requestWithPath("uri=/api/v1/payables/1/pay"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(pd.getTitle()).isEqualTo("Invalid Request");
        assertThat(pd.getProperties()).containsEntry("message", "Payment amount must be greater than zero");
    }

    @Test
    @SuppressWarnings("unchecked")
    void validationErrors_areExposedAsFieldMap() {
        MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
        BindingResult bindingResult = mock(BindingResult.class);
        when(ex.getBindingResult()).thenReturn(bindingResult);
        when(bindingResult.getAllErrors()).thenReturn(List.of(
                new FieldError("invoice", "customerId", "must not be null"),
                new FieldError("invoice", "amount", "must be positive")));

        ProblemDetail pd = handler.handleValidationException(ex, requestWithPath("uri=/api/v1/invoices"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(pd.getTitle()).isEqualTo("Validation Failed");
        assertThat(pd.getProperties()).containsEntry("message", "Validation Failed");
        Map<String, String> errors = (Map<String, String>) pd.getProperties().get("errors");
        assertThat(errors)
                .containsEntry("customerId", "must not be null")
                .containsEntry("amount", "must be positive");
    }

    @Test
    void duplicateResource_withAField_reportsItUnderErrorsForTheForm() {
        ProblemDetail pd = handler.handleDuplicateResourceException(
                new DuplicateResourceException("The username 'Anand' is already taken.", "userName"),
                requestWithPath("uri=/api/v1/users/register"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(pd.getProperties())
                .containsEntry("errors", java.util.Map.of("userName", "The username 'Anand' is already taken."));
    }

    @Test
    void duplicateResource_withoutAField_carriesNoErrors() {
        ProblemDetail pd = handler.handleDuplicateResourceException(
                new DuplicateResourceException("Purchase Order already exists"),
                requestWithPath("uri=/api/v1/purchase-orders"));

        assertThat(pd.getProperties()).doesNotContainKey("errors");
    }

    @Test
    void duplicateResource_reportsTheDuplicateItActuallyFound() {
        ProblemDetail pd = handler.handleDuplicateResourceException(
                new DuplicateResourceException("Purchase Order with PO number PO-2026-000001 already exists"),
                requestWithPath("uri=/api/v1/purchase-orders"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(pd.getTitle()).isEqualTo("Duplicate Resource");
        assertThat(pd.getDetail()).isEqualTo("Purchase Order with PO number PO-2026-000001 already exists");
        assertThat(pd.getProperties())
                .containsEntry("message", "Purchase Order with PO number PO-2026-000001 already exists");
    }

    @Test
    void duplicateResource_withNoMessage_stillSaysSomethingUseful() {
        ProblemDetail pd = handler.handleDuplicateResourceException(
                new DuplicateResourceException(null), requestWithPath("uri=/api/v1/purchase-orders"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(pd.getDetail()).isEqualTo("Database operation failed, Data already exists");
    }

    @Test
    void unknownException_isA500Problem() {
        ProblemDetail pd = handler.handleAllUncaughtException(
                new RuntimeException("boom"), requestWithPath("uri=/api/v1/x"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(pd.getTitle()).isEqualTo("Internal Server Error");
        assertThat(pd.getDetail()).isEqualTo("An unexpected error occurred: boom");
    }

    @Test
    void authorizationDenied_namesTheRoleTheEndpointWanted() {
        // Spring's own message here is the fixed string "Access Denied", which is exactly the
        // problem: the caller learns nothing about what would have let them through.
        ProblemDetail pd = handler.handleAuthorizationDeniedException(
                deniedBy("@orgSecurity.hasAnyOrgRole(#id, 'system-admin', 'hr-admin')"),
                requestWithPath("uri=/api/v1/organization/web/3"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(pd.getTitle()).isEqualTo("Access Denied");
        assertThat(pd.getDetail())
                .startsWith("You do not have permission for this action.")
                .contains("the 'system-admin' or 'hr-admin' roles in this organization");
        assertThat(pd.getProperties())
                .containsEntry("requiredOrganizationRoles", List.of("system-admin", "hr-admin"));
    }

    @Test
    void authorizationDenied_exposesTheRequiredAuthoritiesForTheFrontend() {
        ProblemDetail pd = handler.handleAuthorizationDeniedException(
                deniedBy("hasAuthority('organization:admin')"),
                requestWithPath("uri=/api/v1/organization/creator/4"));

        assertThat(pd.getProperties()).containsEntry("requiredAuthorities", List.of("organization:admin"));
        assertThat(pd.getProperties()).doesNotContainKey("requiredOrganizationRoles");
    }

    @Test
    void authorizationDenied_namesTheMatrixPermissionAndWhereItIsNeeded() {
        // Almost every guard is an access matrix guard now; before this they all fell back to
        // Spring's bare "Access Denied".
        ProblemDetail pd = handler.handleAuthorizationDeniedException(
                deniedBy("@access.canOn(#projectId, 'tasks', 'create')"),
                requestWithPath("uri=/api/v1/task/web"));

        assertThat(pd.getDetail())
                .isEqualTo("You do not have permission for this action. "
                        + "This action requires the 'tasks:create' permission on this project.");
        assertThat(pd.getProperties()).containsEntry("requiredPermissions", List.of("tasks:create"));
        assertThat(pd.getProperties()).doesNotContainKey("requiredAuthorities");
    }

    @Test
    void authorizationDenied_saysOnlyThatItWasRefusedWhenNoExpressionIsAttached() {
        // A denial raised by an AuthorizationManager written in Java carries no expression, so
        // there is nothing to name and nothing should be invented.
        ProblemDetail pd = handler.handleAuthorizationDeniedException(
                new AuthorizationDeniedException("Access Denied"), requestWithPath("uri=/api/v1/x"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(pd.getDetail()).isEqualTo("You do not have permission for this action.");
        assertThat(pd.getProperties()).doesNotContainKey("requiredOrganizationRoles");
    }

    @Test
    void securityAccessDenied_isA403CarryingTheServicesOwnMessage() {
        // Services throw this with a message written for the caller. It used to reach the
        // catch-all handler and come back as a 500, hiding both the status and the reason.
        ProblemDetail pd = handler.handleSecurityAccessDeniedException(
                new org.springframework.security.access.AccessDeniedException(
                        "Only the sender can edit this message"),
                requestWithPath("uri=/api/v1/chat/messages/9"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(pd.getTitle()).isEqualTo("Access Denied");
        assertThat(pd.getDetail()).isEqualTo("Only the sender can edit this message");
        assertThat(pd.getProperties()).containsEntry("message", "Only the sender can edit this message");
    }

    /** A method-security denial carrying the expression that refused it, as Spring builds one. */
    private AuthorizationDeniedException deniedBy(String expression) {
        Expression parsed = mock(Expression.class);
        when(parsed.getExpressionString()).thenReturn(expression);
        return new AuthorizationDeniedException("Access Denied",
                new ExpressionAuthorizationDecision(false, parsed));
    }

    @Test
    void illegalArgument_withEnumMessage_listsAvailableValues() {
        // Message shaped like Java's "No enum constant <fqcn>.<value>" against a real enum.
        String message = "No enum constant org.tornotron.echno_backend.finance.ledger.AccountType.BOGUS";
        ProblemDetail pd = handler.handleIllegalArgumentException(
                new IllegalArgumentException(message), requestWithPath("uri=/api/v1/accounts"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(pd.getTitle()).isEqualTo("Invalid Argument");
        assertThat(pd.getDetail())
                .startsWith("Invalid value 'BOGUS' provided for enum 'AccountType'. Available values:")
                .contains("ASSET");
    }

    /**
     * The case that prompted the handler: {@code GET /api/v1/indents/web/paginated} has no
     * {@code /paginated} route, so "paginated" binds to {@code /{id}} and fails to convert.
     * That used to fall through to the catch-all and answer 500, telling the caller the server
     * had broken when the value was simply wrong.
     */
    @Test
    void pathParameterOfTheWrongType_isA400NamingTheParameterAndTheValue() {
        MethodArgumentTypeMismatchException ex = mock(MethodArgumentTypeMismatchException.class);
        when(ex.getValue()).thenReturn("paginated");
        when(ex.getName()).thenReturn("id");
        doReturn(Long.class).when(ex).getRequiredType();

        ProblemDetail pd = handler.handleMethodArgumentTypeMismatch(
                ex, requestWithPath("uri=/api/v1/indents/web/paginated"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(pd.getTitle()).isEqualTo("Invalid Parameter");
        assertThat(pd.getDetail()).isEqualTo(
                "\"paginated\" is not a valid value for the parameter 'id', "
                        + "which expects a value of type Long.");
        assertThat(pd.getProperties()).containsEntry("details", "uri=/api/v1/indents/web/paginated");
    }

    @Test
    void enumParameterOfTheWrongType_listsWhatItAccepts() {
        MethodArgumentTypeMismatchException ex = mock(MethodArgumentTypeMismatchException.class);
        when(ex.getValue()).thenReturn("BOGUS");
        when(ex.getName()).thenReturn("status");
        doReturn(IndentStatus.class).when(ex).getRequiredType();

        ProblemDetail pd = handler.handleMethodArgumentTypeMismatch(
                ex, requestWithPath("uri=/api/v1/indents/web"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(pd.getDetail())
                .startsWith("\"BOGUS\" is not a valid value for the parameter 'status', "
                        + "which expects one of:")
                .contains("ON_SITE")
                .contains("CANCELLED");
    }

    @Test
    void reportRenderingFailure_isA500NamingTheTemplate() {
        ProblemDetail pd = handler.handleReportRenderingException(
                new ReportRenderingException(
                        "Could not build the report/report report: Exception evaluating SpringEL expression",
                        new IllegalStateException("boom")),
                requestWithPath("uri=/api/v1/generate-report/pdf"));

        assertThat(pd.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(pd.getTitle()).isEqualTo("Report Generation Failed");
        assertThat(pd.getDetail()).contains("report/report");
    }

    /**
     * A spent attempt allowance. The status is the one that means "later" and the wait travels in
     * Retry-After, which is why this handler returns a ResponseEntity where the rest return a bare
     * problem: a header is the one part of the answer the body cannot carry.
     */
    @Test
    void tooManyAttempts_isA429CarryingRetryAfter() {
        ResponseEntity<ProblemDetail> response = handler.handleTooManyAttempts(
                new TooManyAttemptsException("Too many invite code attempts. Try again later.",
                        Duration.ofMinutes(4)),
                requestWithPath("uri=/api/v1/invitation/web/validate/userId/55"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("240");
        ProblemDetail pd = response.getBody();
        assertThat(pd).isNotNull();
        assertThat(pd.getTitle()).isEqualTo("Too Many Requests");
        assertThat(pd.getDetail()).isEqualTo("Too many invite code attempts. Try again later.");
        assertThat(pd.getProperties()).containsEntry("message", "Too many invite code attempts. Try again later.");
    }

    /**
     * Retry-After is whole seconds, so a wait under one second still asks for one. Rounded to zero
     * it would invite the immediate retry the header exists to prevent.
     */
    @Test
    void tooManyAttempts_neverAsksTheClientToRetryImmediately() {
        ResponseEntity<ProblemDetail> response = handler.handleTooManyAttempts(
                new TooManyAttemptsException("Too many invite code attempts. Try again later.",
                        Duration.ofMillis(200)),
                requestWithPath("uri=/api/v1/invitation/web/validate/userId/55"));

        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
    }

    @Test
    void tooManyAttempts_roundsFractionalRetryAfterUpToNextWholeSecond() {
        ResponseEntity<ProblemDetail> response = handler.handleTooManyAttempts(
                new TooManyAttemptsException("Too many assistant questions. Try again later.",
                        Duration.ofMillis(2700)),
                requestWithPath("uri=/api/v1/assistant/ask"));

        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("3");
    }

    @Test
    void billingGatewayRefusal_isA409CarryingTheProvidersReason() {
        ResponseEntity<ProblemDetail> response = handler.handleBillingGatewayException(
                new org.tornotron.echno_backend.billing.gateway.BillingGatewayException(
                        "Razorpay POST /subscriptions/sub_X/cancel failed: 400 Bad Request: {raw body}", 400,
                        "Subscription cannot be cancelled since no billing cycle is going on", null),
                requestWithPath("uri=/api/v1/billing/subscriptions/web/cancel"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ProblemDetail pd = response.getBody();
        assertThat(pd).isNotNull();
        assertThat(pd.getTitle()).isEqualTo("Payment Provider Refused");
        assertThat(pd.getDetail()).isEqualTo(
                "The payment provider refused the request: Subscription cannot be cancelled since no billing cycle is going on");
        assertThat(pd.getProperties()).containsEntry("message", pd.getDetail());
        assertThat(pd.getDetail()).doesNotContain("Razorpay POST", "raw body");
    }

    @Test
    void billingGatewayFailure_isA502WithAFixedMessage() {
        ResponseEntity<ProblemDetail> response = handler.handleBillingGatewayException(
                new org.tornotron.echno_backend.billing.gateway.BillingGatewayException(
                        "Razorpay POST /subscriptions/sub_X/cancel failed: I/O error: connect timed out"),
                requestWithPath("uri=/api/v1/billing/subscriptions/web/cancel"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        ProblemDetail pd = response.getBody();
        assertThat(pd).isNotNull();
        assertThat(pd.getTitle()).isEqualTo("Payment Provider Unavailable");
        assertThat(pd.getDetail()).isEqualTo("The payment provider could not complete the request; try again in a few minutes.");
        assertThat(pd.getProperties()).containsEntry("retryable", true);
    }

    @Test
    void billingGatewayCredentialFailure_isA502NotTheProvidersWords() {
        ResponseEntity<ProblemDetail> response = handler.handleBillingGatewayException(
                new org.tornotron.echno_backend.billing.gateway.BillingGatewayException(
                        "Razorpay GET /subscriptions/sub_X failed: 401", 401, "Authentication failed", null),
                requestWithPath("uri=/api/v1/billing/subscriptions/web/cancel"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody().getDetail()).doesNotContain("Authentication failed");
    }
}
