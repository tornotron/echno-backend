package org.tornotron.echno_backend.common.exception;

import java.time.Duration;
import org.tornotron.echno_backend.billing.gateway.BillingGatewayException;
import org.tornotron.echno_backend.billing.gateway.BillingNotConfiguredException;
import org.tornotron.echno_backend.billing.gateway.MandatePolicyViolationException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authorization.ExpressionAuthorizationDecision;
import org.springframework.validation.FieldError;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.tornotron.echno_backend.common.response.SubscriptionErrorResponse;

import java.nio.file.AccessDeniedException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;


/**
 * Translates exceptions into RFC 7807 {@link ProblemDetail} responses.
 *
 * <p>Each problem carries the standard {@code type}/{@code title}/{@code status}/
 * {@code detail} fields. For backward compatibility with the echno-core API client
 * (which reads {@code message}, {@code details} and, on validation errors,
 * {@code errors}) those keys are preserved as problem properties with their existing
 * values: {@code message} mirrors {@code detail}, {@code details} is the request
 * description, and {@code timestamp} the moment of failure.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * Builds a problem carrying both the RFC 7807 fields and the legacy keys the
     * existing clients read. The HTTP status still comes from each handler's
     * {@code @ResponseStatus}; the same status is echoed in the body.
     */
    private ProblemDetail problem(HttpStatus status, String title, String detail, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        pd.setProperty("message", detail);
        pd.setProperty("details", request.getDescription(false));
        pd.setProperty("timestamp", LocalDateTime.now());
        return pd;
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleResourceNotFoundException(ResourceNotFoundException ex, WebRequest request) {
        logger.error("Resource not found exception: ", ex);
        return problem(HttpStatus.NOT_FOUND, "Resource Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(TenantAccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ProblemDetail handleTenantAccessDeniedException(TenantAccessDeniedException ex, WebRequest request) {
        logger.warn("Tenant access denied: {}", ex.getMessage());
        return problem(HttpStatus.FORBIDDEN, "Access Denied",
                "Access to this resource is not permitted for your organization", request);
    }

    @ExceptionHandler(UnbalancedEntryException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleUnbalancedEntryException(UnbalancedEntryException ex, WebRequest request) {
        logger.error("Unbalanced entry exception: ", ex);
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Unbalanced Journal Entry", ex.getMessage(), request);
    }

    @ExceptionHandler(InvalidJournalException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleInvalidJournalException(InvalidJournalException ex, WebRequest request) {
        logger.error("Invalid journal exception: ", ex);
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid Journal", ex.getMessage(), request);
    }

    @ExceptionHandler({AccountNotFoundException.class, EntityNotFoundException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleAccountNotFoundException(RuntimeException ex, WebRequest request) {
        logger.error("Account not found exception: ", ex);
        return problem(HttpStatus.NOT_FOUND, "Account Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(PeriodClosedException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handlePeriodClosedException(PeriodClosedException ex, WebRequest request) {
        logger.error("Period closed exception: ", ex);
        return problem(HttpStatus.CONFLICT, "Period Closed", ex.getMessage(), request);
    }

    @ExceptionHandler(DuplicateIdempotencyKeyException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleDuplicateIdempotencyKeyException(DuplicateIdempotencyKeyException ex, WebRequest request) {
        logger.error("Duplicate idempotency key exception: ", ex);
        return problem(HttpStatus.CONFLICT, "Duplicate Idempotency Key", ex.getMessage(), request);
    }

    /**
     * A write that kept colliding with a concurrent change on the same rows and used up its
     * serialization retries. 409 rather than 503: the service is healthy and every other
     * request is being served, so signalling unavailability would be untrue and would push
     * clients and proxies into backing off from the whole API. It is the same shape as the
     * other "someone else got there first" answers here, and the retryable flag tells the
     * client it may simply send the request again.
     */
    @ExceptionHandler({TransactionRetriesExhaustedException.class, CannotAcquireLockException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleSerializationConflict(Exception ex, WebRequest request) {
        logger.warn("Serialization conflict, request not applied: {}", ex.getMessage());
        ProblemDetail pd = problem(HttpStatus.CONFLICT, "Concurrent Update Conflict",
                "Someone else changed the same records at the same time, so the request was not "
                        + "applied. Please try again.", request);
        pd.setProperty("retryable", true);
        pd.setProperty("retryAfterSeconds", 1);
        return pd;
    }

    /**
     * The compliance model produced nothing usable: unreachable, an error from the
     * endpoint, or an answer cut short by its token limit. Answered as 502 because the
     * request was well formed and the caller has nothing to correct, and marked retryable
     * because the same request is worth sending again once the endpoint is behaving.
     *
     * <p>The detail is the exception's own message on purpose. It names which of those
     * happened, and for a truncated answer it carries the token budget and what the model
     * spent against it, which is what the operator needs to size the limit. Before this
     * existed the same failures were absorbed into an empty result and reported to the
     * user as a successful run that produced no compliances.
     */
    @ExceptionHandler(ComplianceAiException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public ProblemDetail handleComplianceAiFailure(ComplianceAiException ex, WebRequest request) {
        logger.error("Compliance AI generation failed: {}", ex.getMessage());
        ProblemDetail pd = problem(HttpStatus.BAD_GATEWAY, "Compliance AI Unavailable", ex.getMessage(), request);
        pd.setProperty("retryable", true);
        return pd;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleValidationException(MethodArgumentNotValidException exception, WebRequest request) {
        Map<String, String> errors = new HashMap<>();
        exception.getBindingResult().getAllErrors().forEach((error) -> {
            String fieldName = ((FieldError) error).getField();
            String errorMessage = error.getDefaultMessage();
            errors.put(fieldName, errorMessage);
        });

        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "Validation Failed", "Validation Failed", request);
        pd.setProperty("errors", errors);
        return pd;
    }

    /**
     * The same 400 as above, for a bean validated outside Spring's own argument binding. A
     * payload that arrives as the JSON string part of a multipart request has to be
     * deserialized and validated by hand, and that raises this rather than
     * {@link MethodArgumentNotValidException}. Without this it would fall through to the
     * catch-all handler and be reported as a 500.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleConstraintViolationException(ConstraintViolationException exception,
                                                           WebRequest request) {
        Map<String, String> errors = new HashMap<>();
        for (ConstraintViolation<?> violation : exception.getConstraintViolations()) {
            errors.put(violation.getPropertyPath().toString(), violation.getMessage());
        }

        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "Validation Failed", "Validation Failed", request);
        pd.setProperty("errors", errors);
        return pd;
    }

    /**
     * A service refusing a request for a reason it states, such as an attendance correction for an
     * employee with no shift. Attendance and billing raise this directly and their endpoints
     * document a 400; with no handler it reached the catch-all and answered 500.
     *
     * <p>Only the type itself means that. Its subclasses come from the validation framework
     * reporting a badly declared constraint, which is a server fault and stays a 500.
     */
    @ExceptionHandler(ValidationException.class)
    public ProblemDetail handleRefusedRequest(ValidationException ex, WebRequest request) {
        if (ex.getClass() != ValidationException.class) {
            return handleAllUncaughtException(ex, request);
        }
        logger.info("Request refused: {}", ex.getMessage());
        return problem(HttpStatus.BAD_REQUEST, "Invalid Request", ex.getMessage(), request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleDataIntegrityViolationException(DataIntegrityViolationException ex, WebRequest request) {
        logger.error("Data integrity violation: ", ex);
        return problem(HttpStatus.CONFLICT, "Data Integrity Violation",
                "Database operation failed, Data Integrity violation", request);
    }

    /**
     * Reports the duplicate the service actually found.
     *
     * <p>This used to answer "Database operation failed, Data already exists" and throw
     * {@code ex.getMessage()} away, which cost a QA pass on staging: the backend knew it had
     * been handed a purchase order number it already held, said so in the exception, and the
     * user was told only that something was a duplicate. It was reported as a double-submit
     * bug rather than the numbering fault it was.
     *
     * <p>Every message this exception carries names the field and the value that clashed and is
     * already written for a person to read, so passing it through leaks nothing a caller who
     * just sent that value does not have.
     */
    @ExceptionHandler(org.tornotron.echno_backend.user.SharedUserException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleSharedUserException(org.tornotron.echno_backend.user.SharedUserException ex,
                                                   WebRequest request) {
        logger.warn("Shared user change refused: {}", ex.getMessage());
        return problem(HttpStatus.CONFLICT, "Shared User", ex.getMessage(), request);
    }

    @ExceptionHandler(DuplicateResourceException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleDuplicateResourceException(DuplicateResourceException ex, WebRequest request) {
        logger.error("Duplicate resource: ", ex);
        String detail = (ex.getMessage() == null || ex.getMessage().isBlank())
                ? "Database operation failed, Data already exists"
                : ex.getMessage();
        ProblemDetail pd = problem(HttpStatus.CONFLICT, "Duplicate Resource", detail, request);
        if (ex.getField() != null) {
            // Same key and shape as a validation failure, so a form marks the taken field.
            pd.setProperty("errors", Map.of(ex.getField(), detail));
        }
        return pd;
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ProblemDetail handleAccessDeniedException(AccessDeniedException ex, WebRequest request) {
        logger.error("Access denied: ", ex);
        return problem(HttpStatus.FORBIDDEN, "Access Denied", "Access denied", request);
    }

    @ExceptionHandler(com.fasterxml.jackson.core.JsonProcessingException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleJsonProcessingException(com.fasterxml.jackson.core.JsonProcessingException ex, WebRequest request) {
        logger.error("JSON processing error: ", ex);
        return problem(HttpStatus.BAD_REQUEST, "Malformed JSON",
                "Invalid JSON format: " + ex.getOriginalMessage(), request);
    }

    /**
     * A path no handler and no static resource answers. Spring raises these itself for an
     * unmapped URL; without this they fell into the catch-all below and left as a 500 with
     * a stack trace in the log for what is a client typo (#820).
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleNoHandler(Exception ex, WebRequest request) {
        logger.debug("No handler for request: {}", ex.getMessage());
        return problem(HttpStatus.NOT_FOUND, "Not Found", "No resource at this path", request);
    }

    /**
     * The request errors Spring MVC raises itself before a handler runs: a method the path does
     * not map, a missing query parameter, header or multipart part, an unsupported or
     * unacceptable media type, an oversized upload, a {@code ResponseStatusException}. Each of
     * these already knows its status ({@link ErrorResponse}), so it is answered with that
     * status and headers, such as {@code Allow} on a 405. They used to fall into the catch-all
     * below and leave as a 500 that was logged and alerted on as a server fault (#860).
     *
     * <p>More specific handlers in this class, such as the 404 for an unmapped path and the
     * validation 400s, still take precedence over this one.
     */
    @ExceptionHandler({
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class,
            ServletRequestBindingException.class,
            MissingServletRequestPartException.class,
            MaxUploadSizeExceededException.class,
            AsyncRequestTimeoutException.class,
            ErrorResponseException.class})
    public ResponseEntity<ProblemDetail> handleFrameworkRequestError(Exception ex, WebRequest request) {
        ErrorResponse errorResponse = (ErrorResponse) ex;
        HttpStatus status = HttpStatus.resolve(errorResponse.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        if (status.is5xxServerError()) {
            logger.error("Request failed: ", ex);
        } else {
            logger.debug("Rejected request: {}", ex.getMessage());
        }
        String detail = errorResponse.getBody().getDetail() != null
                ? errorResponse.getBody().getDetail()
                : ex.getMessage();
        ProblemDetail pd = problem(status, status.getReasonPhrase(), detail, request);
        return ResponseEntity.status(status)
                .headers(errorResponse.getHeaders())
                .body(pd);
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ProblemDetail handleAllUncaughtException(Exception ex, WebRequest request) {
        logger.error("Unknown error occurred: ", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error",
                "An unexpected error occurred: " + ex.getMessage(), request);
    }

    /**
     * A request body that could not be read. Says what is actually wrong with it, because "missing"
     * for every failure hid a date-time format mismatch behind a registration outage: "missing" is
     * kept for a body that really is empty, and a field that failed to parse is named along with
     * what it expects.
     *
     * <p>Built from the failure's parts and never from its message, which quotes the rejected
     * value. The value can be anything a client typed, so it stays out of the answer and the log.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleUnreadableRequestBody(HttpMessageNotReadableException ex, WebRequest request) {
        UnreadableBody unreadable = UnreadableBody.of(ex);
        logger.info("Unreadable request body: {}", unreadable.detail());
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "Malformed Request", unreadable.detail(), request);
        if (unreadable.field() != null) {
            pd.setProperty("errors", Map.of(unreadable.field(), unreadable.detail()));
        }
        return pd;
    }

    /**
     * An operation whose attempt allowance is spent.
     *
     * <p>Returned as a {@link ResponseEntity} rather than a bare {@link ProblemDetail} so it can
     * carry {@code Retry-After}, which is the one thing a well-behaved client needs and the one
     * thing a wrong number in the body cannot supply. The detail is deliberately uninformative
     * about how much allowance remains, since that would pace whoever provoked it; the header is
     * not, because it says only when the refusal ends, which the client is entitled to know.
     */
    @ExceptionHandler(TooManyAttemptsException.class)
    public ResponseEntity<ProblemDetail> handleTooManyAttempts(TooManyAttemptsException ex, WebRequest request) {
        logger.warn("Attempt allowance exhausted: {}", ex.getMessage());
        ProblemDetail body = problem(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", ex.getMessage(), request);
        Duration retryAfter = ex.getRetryAfter();
        long seconds = retryAfter.toSeconds();
        long retryAfterSeconds = Math.max(1L, retryAfter.toNanosPart() > 0 ? seconds + 1L : seconds);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds))
                .body(body);
    }

    /**
     * A refused {@code @PreAuthorize}, answered with the permission that would have satisfied it.
     *
     * <p>Spring's own message is the fixed string "Access Denied", which tells a caller that
     * something was refused but never what. The expression that refused it travels on the failure,
     * and it is the one authoritative statement of the requirement, so it is read back out and
     * named here. The role and permission names are also exposed as problem properties, so the
     * frontend can act on them without parsing the sentence.
     *
     * <p>An expression this cannot describe gets a plain refusal rather than a guess.
     */
    @ExceptionHandler(AuthorizationDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ProblemDetail handleAuthorizationDeniedException(AuthorizationDeniedException ex, WebRequest request) {
        String expression = deniedExpression(ex);
        AuthorizationRequirement requirement = AuthorizationRequirement.from(expression);
        String described = requirement.describe();

        logger.warn("Authorization denied on {} by expression [{}]", request.getDescription(false), expression);

        String detail = described == null
                ? "You do not have permission for this action."
                : "You do not have permission for this action. " + described;

        ProblemDetail pd = problem(HttpStatus.FORBIDDEN, "Access Denied", detail, request);
        if (!requirement.getOrganizationRoles().isEmpty()) {
            pd.setProperty("requiredOrganizationRoles", requirement.getOrganizationRoles());
        }
        if (!requirement.getAuthorities().isEmpty()) {
            pd.setProperty("requiredAuthorities", requirement.getAuthorities());
        }
        if (!requirement.getPermissions().isEmpty()) {
            pd.setProperty("requiredPermissions", requirement.getPermissions());
        }
        return pd;
    }

    /**
     * Handles a refusal raised by our own code rather than by an annotation.
     *
     * <p>Services throw Spring Security's {@code AccessDeniedException} with a message that already
     * says what was wrong ("Only the sender can edit this message"). Without this handler that
     * exception fell through to the catch-all and came back as a 500, which is both the wrong
     * status and the wrong story. The message is written for the caller, so it is passed through.
     */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ProblemDetail handleSecurityAccessDeniedException(
            org.springframework.security.access.AccessDeniedException ex, WebRequest request) {
        logger.warn("Access denied on {}: {}", request.getDescription(false), ex.getMessage());
        return problem(HttpStatus.FORBIDDEN, "Access Denied", ex.getMessage(), request);
    }

    /**
     * The {@code @PreAuthorize} expression behind a denial, when the failure carries one.
     *
     * <p>Method security attaches an {@link ExpressionAuthorizationDecision} holding the very
     * expression that was evaluated. Anything else (a denial from an {@code AuthorizationManager}
     * written in Java, for instance) carries no expression and yields null.
     */
    private String deniedExpression(AuthorizationDeniedException ex) {
        if (ex.getAuthorizationResult() instanceof ExpressionAuthorizationDecision decision) {
            return decision.getExpression().getExpressionString();
        }
        return null;
    }

    @ExceptionHandler(DatabaseOperationException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ProblemDetail handleDatabaseOperationException(DatabaseOperationException ex, WebRequest request) {
        logger.error("Database operation failed: ", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Database Operation Failed", ex.getMessage(), request);
    }

    @ExceptionHandler(InvalidAttendanceSequenceException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleInvalidAttendanceSequenceException(InvalidAttendanceSequenceException ex, WebRequest request) {
        logger.error("Invalid Attendance marking sequence: ", ex);
        return problem(HttpStatus.CONFLICT, "Invalid Attendance Sequence", ex.getMessage(), request);
    }

    @ExceptionHandler(GeofenceExceptionReasonRequiredException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleGeofenceExceptionReasonRequiredException(
            GeofenceExceptionReasonRequiredException ex, WebRequest request) {
        logger.info("Attendance marked outside the geofence without a reason: {}", ex.getMessage());
        ProblemDetail pd = problem(HttpStatus.UNPROCESSABLE_ENTITY,
                "Geofence Exception Reason Required", ex.getMessage(), request);
        pd.setProperty("distanceMeters", ex.getDistanceMeters());
        pd.setProperty("geofenceRadiusMeters", ex.getRadiusMeters());
        return pd;
    }

    @ExceptionHandler(InsufficientStockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleInsufficientStockException(InsufficientStockException ex, WebRequest request) {
        logger.error("Insufficient stock: ", ex);
        return problem(HttpStatus.CONFLICT, "Insufficient Stock", ex.getMessage(), request);
    }

    @ExceptionHandler(UnprocessableRequestException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleUnprocessableRequestException(UnprocessableRequestException ex, WebRequest request) {
        logger.info("Unprocessable request: {}", ex.getMessage());
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable Request", ex.getMessage(), request);
    }

    @ExceptionHandler(InvalidRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleInvalidRequestException(InvalidRequestException ex, WebRequest request) {
        logger.error("Invalid request: ", ex);
        return problem(HttpStatus.BAD_REQUEST, "Invalid Request", ex.getMessage(), request);
    }

    @ExceptionHandler(BillingNotConfiguredException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleBillingNotConfiguredException(BillingNotConfiguredException ex, WebRequest request) {
        logger.info("Billing not configured: {}", ex.getMessage());
        return problem(HttpStatus.CONFLICT, "Billing Not Configured", ex.getMessage(), request);
    }

    /**
     * A payment provider call that did not go through. When the provider answered and refused
     * the request for a reason it gave (a cancel the subscription's state does not allow, for
     * one), that reason is the answer, as a 409: the request reached the provider and the
     * state it found is the conflict. Anything else (a timeout, a 5xx, a credentials failure,
     * an answer the adapter could not read) is a 502 with a fixed message, worth retrying.
     *
     * <p>The exception's own message stays in the log. It quotes the provider's raw response
     * and names the endpoint, which is for whoever is debugging, not for the billing page.
     */
    @ExceptionHandler(BillingGatewayException.class)
    public ResponseEntity<ProblemDetail> handleBillingGatewayException(BillingGatewayException ex, WebRequest request) {
        if (ex.isProviderRefusal()) {
            logger.warn("Payment provider refused the request: {}", ex.getMessage());
            ProblemDetail pd = problem(HttpStatus.CONFLICT, "Payment Provider Refused",
                    "The payment provider refused the request: " + ex.providerReason(), request);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
        }
        logger.error("Payment provider call failed: {}", ex.getMessage(), ex);
        ProblemDetail pd = problem(HttpStatus.BAD_GATEWAY, "Payment Provider Unavailable",
                "The payment provider could not complete the request; try again in a few minutes.", request);
        pd.setProperty("retryable", true);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(pd);
    }

    @ExceptionHandler(MandatePolicyViolationException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleMandatePolicyViolationException(MandatePolicyViolationException ex, WebRequest request) {
        logger.info("Mandate policy violation: {}", ex.getMessage());
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "Mandate Policy Violation", ex.getMessage(), request);
    }

    @ExceptionHandler(NoActiveSubscriptionException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleNoActiveSubscriptionException(NoActiveSubscriptionException ex, WebRequest request) {
        logger.error("No active subscription: ", ex);
        return problem(HttpStatus.CONFLICT, "No Active Subscription", ex.getMessage(), request);
    }

    @ExceptionHandler(PlanNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handlePlanNotFoundException(PlanNotFoundException ex, WebRequest request) {
        logger.error("Plan not found: ", ex);
        return problem(HttpStatus.NOT_FOUND, "Plan Not Found", ex.getMessage(), request);
    }

    @ExceptionHandler(SubscriptionAccessDeniedException.class)
    @ResponseStatus(HttpStatus.PAYMENT_REQUIRED)
    public SubscriptionErrorResponse handleSubscriptionAccessDenied(
            SubscriptionAccessDeniedException ex,
            HttpServletRequest request
    ) {
        logger.warn("Subscription access denied: {} | Path: {} | Feature: {}",
                ex.getMessage(),
                request.getRequestURI(),
                ex.getFeatureCode());

        SubscriptionErrorResponse.SubscriptionErrorResponseBuilder builder = SubscriptionErrorResponse.builder()
                .error("subscription_required")
                .message(ex.getMessage())
                .timestamp(Instant.now())
                .path(request.getRequestURI());
        if (ex.hasAccessResult()) {
            Map<String, Object> details = new HashMap<>();
            details.put("reason", ex.getReason());

            if (ex.getFeatureCode() != null) {
                details.put("feature", ex.getFeatureCode());
            }

            if (ex.getCurrentUsage() != null) {
                details.put("currentUsage", ex.getCurrentUsage());
            }
            if (ex.getQuotaLimit() != null) {
                details.put("quotaLimit", ex.getQuotaLimit());
            }

            builder.details(details);
        }

        return builder.build();

    }

    @ExceptionHandler(TenantIdMissingException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleTenantIdMissingException(TenantIdMissingException ex, WebRequest request) {
        logger.error("Tenant ID is missing: ", ex);
        return problem(HttpStatus.BAD_REQUEST, "Tenant Id Missing", ex.getMessage(), request);
    }

    @ExceptionHandler(FileUploadException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ProblemDetail handleFileUploadException(FileUploadException ex, WebRequest request) {
        logger.error("File upload failed: ", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "File Upload Failed", ex.getMessage(), request);
    }

    /**
     * A report that could not be rendered, answered with the document that failed.
     *
     * <p>Still a 500, because nothing the caller sent is at fault and there is nothing
     * for them to correct. What changes is that the body names the template and carries
     * the underlying reason instead of "An unexpected error occurred", which is what a
     * broken template expression used to look like from the outside.
     */
    @ExceptionHandler(ReportRenderingException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ProblemDetail handleReportRenderingException(ReportRenderingException ex, WebRequest request) {
        logger.error("Report rendering failed: ", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Report Generation Failed", ex.getMessage(), request);
    }

    /**
     * A path or query parameter that could not be converted to the type the handler takes.
     *
     * <p>Without this the exception fell through to the catch-all and a mistyped URL came
     * back as a 500. {@code GET /api/v1/indents/web/paginated} is the case that prompted
     * it: there is no {@code /paginated} route on that controller, so "paginated" binds to
     * {@code /{id}}, fails to convert to a {@code Long}, and the caller is told the server
     * broke rather than that the value is wrong. The caller sent the value, so the value is
     * safe to quote back at them, and naming the parameter is the difference between a
     * usable answer and a guess.
     *
     * <p>An enum parameter lists what it will accept, matching what
     * {@link #handleIllegalArgumentException} already does for the same mistake made
     * somewhere the binder does not catch it, so the API answers a bad enum the same way
     * wherever it arrives.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleMethodArgumentTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                          WebRequest request) {
        logger.warn("Parameter type mismatch: ", ex);
        Class<?> required = ex.getRequiredType();
        String expected;
        if (required == null) {
            expected = ".";
        } else if (required.isEnum()) {
            expected = ", which expects one of: " + Arrays.stream(required.getEnumConstants())
                    .map(Object::toString)
                    .collect(Collectors.joining(", ")) + ".";
        } else {
            expected = ", which expects a value of type " + required.getSimpleName() + ".";
        }
        String detail = "\"" + ex.getValue() + "\" is not a valid value for the parameter '"
                + ex.getName() + "'" + expected;
        return problem(HttpStatus.BAD_REQUEST, "Invalid Parameter", detail, request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalArgumentException(IllegalArgumentException ex, WebRequest request) {
        logger.error("Illegal argument: ", ex);
        String errorMessage = "Invalid input provided: " + ex.getMessage();
        String invalidValue;
        String enumClassName;
        String availableEnums = null;

        Pattern enumErrorPattern = Pattern.compile("No enum constant (\\S+)\\.(\\S+)");
        Matcher matcher = enumErrorPattern.matcher(ex.getMessage());

        if (matcher.find()) {
            enumClassName = matcher.group(1);
            invalidValue = matcher.group(2);

            try {
                Class<?> enumClass = Class.forName(enumClassName);
                if (enumClass.isEnum()) {
                    availableEnums = Arrays.stream(enumClass.getEnumConstants())
                            .map(Object::toString)
                            .collect(Collectors.joining(", "));
                }
            } catch (ClassNotFoundException e) {
                logger.warn("Could not load enum class for listing values: " + enumClassName, e);
            }

            errorMessage = String.format("Invalid value '%s' provided for enum '%s'. Available values: %s",
                    invalidValue,
                    enumClassName.substring(enumClassName.lastIndexOf('.') + 1),
                    (availableEnums != null ? availableEnums : "N/A"));
        }

        return problem(HttpStatus.BAD_REQUEST, "Invalid Argument", errorMessage, request);
    }
}
