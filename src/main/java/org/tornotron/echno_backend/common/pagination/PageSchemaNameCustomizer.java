package org.tornotron.echno_backend.common.pagination;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Publishes each {@link PageResponse} schema under the name its list had before the envelope.
 *
 * <p>springdoc names a generic schema after the class and its type argument, so
 * {@code PageResponse<EmployeeDto>} would be published as {@code PageResponseEmployeeDto}. Until
 * #918 the same list was a Spring {@code Page} and was published as {@code PageEmployeeDto}. A
 * client generated from the document (the iOS app's is) names its types after the schemas, so a
 * rename would break its build the next time it regenerates, for no change on the wire. This
 * customizer renames {@code PageResponseX} to {@code PageX} and repoints every reference.
 *
 * <p>Naming the schema through {@code @Schema(name = ...)} on the record does not work for a
 * generic type: every instantiation would collapse into one schema with one row type.
 */
@Component
@Slf4j
public class PageSchemaNameCustomizer implements OpenApiCustomizer {

    private static final String GENERATED_PREFIX = PageResponse.class.getSimpleName();
    private static final String PUBLISHED_PREFIX = "Page";
    private static final String REF_PREFIX = "#/components/schemas/";

    @Override
    public void customise(OpenAPI openApi) {
        Components components = openApi.getComponents();
        if (components == null || components.getSchemas() == null) {
            return;
        }
        Map<String, String> renames = renames(components.getSchemas());
        if (renames.isEmpty()) {
            return;
        }
        Map<String, Schema> schemas = new LinkedHashMap<>();
        components.getSchemas().forEach((name, schema) -> schemas.put(renames.getOrDefault(name, name), schema));
        components.setSchemas(schemas);

        Set<Schema<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Schema<?> schema : schemas.values()) {
            repoint(schema, renames, visited);
        }
        if (openApi.getPaths() != null) {
            for (PathItem path : openApi.getPaths().values()) {
                for (Operation operation : path.readOperations()) {
                    repoint(operation, renames, visited);
                }
            }
        }
    }

    private static Map<String, String> renames(Map<String, Schema> schemas) {
        Map<String, String> renames = new LinkedHashMap<>();
        for (String name : schemas.keySet()) {
            if (!name.startsWith(GENERATED_PREFIX) || name.length() == GENERATED_PREFIX.length()) {
                continue;
            }
            String published = PUBLISHED_PREFIX + name.substring(GENERATED_PREFIX.length());
            if (schemas.containsKey(published)) {
                // Another type already holds the name; leave this one as generated rather than
                // overwrite it.
                log.warn("Not renaming schema {}: {} already exists", name, published);
                continue;
            }
            renames.put(name, published);
        }
        return renames;
    }

    private static void repoint(Operation operation, Map<String, String> renames, Set<Schema<?>> visited) {
        if (operation.getParameters() != null) {
            for (Parameter parameter : operation.getParameters()) {
                repoint(parameter.getSchema(), renames, visited);
                repoint(parameter.getContent(), renames, visited);
            }
        }
        if (operation.getRequestBody() != null) {
            repoint(operation.getRequestBody().getContent(), renames, visited);
        }
        if (operation.getResponses() != null) {
            for (ApiResponse response : operation.getResponses().values()) {
                repoint(response.getContent(), renames, visited);
            }
        }
    }

    private static void repoint(Content content, Map<String, String> renames, Set<Schema<?>> visited) {
        if (content == null) {
            return;
        }
        for (MediaType mediaType : content.values()) {
            repoint(mediaType.getSchema(), renames, visited);
        }
    }

    @SuppressWarnings("unchecked")
    private static void repoint(Schema<?> schema, Map<String, String> renames, Set<Schema<?>> visited) {
        if (schema == null || !visited.add(schema)) {
            return;
        }
        String ref = schema.get$ref();
        if (ref != null && ref.startsWith(REF_PREFIX)) {
            String renamed = renames.get(ref.substring(REF_PREFIX.length()));
            if (renamed != null) {
                schema.set$ref(REF_PREFIX + renamed);
            }
        }
        List<Schema<?>> children = new ArrayList<>();
        if (schema.getProperties() != null) {
            schema.getProperties().values().forEach(child -> children.add(child));
        }
        children.add(schema.getItems());
        children.add(schema.getNot());
        if (schema.getAdditionalProperties() instanceof Schema<?> additional) {
            children.add(additional);
        }
        addAll(children, schema.getAllOf());
        addAll(children, schema.getAnyOf());
        addAll(children, schema.getOneOf());
        for (Schema<?> child : children) {
            repoint(child, renames, visited);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void addAll(List<Schema<?>> into, Collection<? extends Schema> schemas) {
        if (schemas != null) {
            for (Schema schema : schemas) {
                into.add(schema);
            }
        }
    }
}
