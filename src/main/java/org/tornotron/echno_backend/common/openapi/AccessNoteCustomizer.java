package org.tornotron.echno_backend.common.openapi;

import io.swagger.v3.oas.models.Operation;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;

/**
 * Ends each operation's description with who may call it, read from the handler's own
 * {@code @PreAuthorize} and {@code @RequireSubscription}, so the document cannot drift from the
 * guard.
 */
@Component
public class AccessNoteCustomizer implements OperationCustomizer {

    /** How the paragraph on the caller's permission begins. */
    public static final String ACCESS_PREFIX = "Access: requires ";

    /** How the paragraph on the organization's subscription begins. */
    public static final String MODULE_PREFIX = "Module: ";

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        PreAuthorize guard = handlerMethod.getMethodAnnotation(PreAuthorize.class);
        if (guard == null) {
            guard = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), PreAuthorize.class);
        }
        if (guard != null) {
            AccessPhrases.describe(guard.value())
                    .ifPresent(phrase -> append(operation, ACCESS_PREFIX + phrase + "."));
        }
        RequireSubscription subscription = handlerMethod.getMethodAnnotation(RequireSubscription.class);
        if (subscription == null) {
            subscription = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getBeanType(), RequireSubscription.class);
        }
        if (subscription != null) {
            append(operation, MODULE_PREFIX + "the organization's subscription must include `"
                    + subscription.feature() + "`.");
        }
        return operation;
    }

    private void append(Operation operation, String paragraph) {
        String description = operation.getDescription();
        operation.setDescription(description == null || description.isBlank()
                ? paragraph : description + "\n\n" + paragraph);
    }
}
