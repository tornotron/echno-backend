package org.tornotron.echno_backend.common.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Describes the schemas that have no class of this codebase to carry an annotation: the page
 * wrappers, one per listed record type, and the framework's own types.
 */
@Component
public class SharedSchemaDescriptionCustomizer implements OpenApiCustomizer {

    private static final Map<String, String> FRAMEWORK = Map.of(
            "Pageable", "Paging and sorting of a list request.",
            "PageableObject", "The paging that produced a page of results.",
            "SortObject", "How a page of results is sorted.",
            "ProblemDetail", "An error, in the RFC 7807 problem format.",
            "SseEmitter", "A server-sent event stream.");

    @Override
    public void customise(OpenAPI openApi) {
        if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
            return;
        }
        openApi.getComponents().getSchemas().forEach(this::describe);
    }

    private void describe(String name, Schema<?> schema) {
        if (schema.getDescription() != null) {
            return;
        }
        if (FRAMEWORK.containsKey(name)) {
            schema.setDescription(FRAMEWORK.get(name));
        } else if (name.startsWith("Page") && schema.getProperties() != null
                && schema.getProperties().containsKey("totalElements")) {
            schema.setDescription("One page of a list, with the totals across all pages.");
        }
    }
}
