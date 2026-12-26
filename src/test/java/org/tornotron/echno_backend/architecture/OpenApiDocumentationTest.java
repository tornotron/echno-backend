package org.tornotron.echno_backend.architecture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.tornotron.echno_backend.common.openapi.AccessNoteCustomizer;
import org.tornotron.echno_backend.common.openapi.AccessPhrases;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every operation in the API document says what it does, and every parameter, schema and schema property
 * says what it is.
 *
 * <p>Reads {@code docs/openapi.json}, which {@code OpenApiSnapshotTest} holds equal to what the code
 * produces. The paragraphs {@link AccessNoteCustomizer} writes from the guards do not count as a
 * description: they say who may call an operation, not what it does.
 *
 * <p>{@code openapi-undocumented-operations.txt} lists the operations still without a description of
 * their own, one {@code METHOD path} per line. {@code openapi-undocumented-properties.txt} does the same
 * for schema properties, one {@code Schema.property} per line. Both lists may only shrink.
 */
class OpenApiDocumentationTest {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

    private static final Map<String, JsonNode> OPERATIONS = new LinkedHashMap<>();

    private static JsonNode document;

    @BeforeAll
    static void readDocument() throws IOException {
        document = new ObjectMapper().readTree(Path.of("docs", "openapi.json").toFile());
        document.get("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(method -> {
            if (METHODS.contains(method.getKey())) {
                OPERATIONS.put(method.getKey().toUpperCase() + " " + path.getKey(), method.getValue());
            }
        }));
    }

    @Test
    void everyOperationHasASummary() {
        assertThat(OPERATIONS.entrySet().stream()
                .filter(operation -> operation.getValue().path("summary").asText("").isBlank())
                .map(Map.Entry::getKey))
                .as("Give the handler @Operation(summary = ..., description = ...), then regenerate "
                        + "the document with -PupdateOpenApiSnapshot")
                .isEmpty();
    }

    @Test
    void onlyListedOperationsLackADescription() throws IOException {
        Set<String> undocumented = OPERATIONS.entrySet().stream()
                .filter(operation -> ownDescription(operation.getValue()).isEmpty())
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> listed = allowlist("openapi-undocumented-operations.txt");

        assertThat(undocumented.stream().filter(operation -> !listed.contains(operation)))
                .as("New operations need @Operation(description = ...); the list is not for them")
                .isEmpty();
        assertThat(listed.stream().filter(operation -> !undocumented.contains(operation)))
                .as("These are described or gone: delete them from openapi-undocumented-operations.txt")
                .isEmpty();
    }

    @Test
    void everyParameterHasADescription() {
        Set<String> undescribed = new TreeSet<>();
        OPERATIONS.forEach((name, operation) -> operation.path("parameters").forEach(parameter -> {
            if (parameter.path("description").asText("").isBlank()) {
                undescribed.add(name + " " + parameter.path("name").asText());
            }
        }));

        assertThat(undescribed)
                .as("Add @Parameter(description = ...), or a shared wording in ParameterDescriptions "
                        + "if the name means the same everywhere")
                .isEmpty();
    }

    @Test
    void everySchemaHasADescription() {
        List<String> undescribed = new ArrayList<>();
        document.path("components").path("schemas").fields().forEachRemaining(schema -> {
            if (schema.getValue().path("description").asText("").isBlank()) {
                undescribed.add(schema.getKey());
            }
        });

        assertThat(undescribed)
                .as("Add @Schema(description = ...) to the class, then regenerate the document")
                .isEmpty();
    }

    @Test
    void onlyListedPropertiesLackADescription() throws IOException {
        Set<String> undocumented = new TreeSet<>();
        document.path("components").path("schemas").fields().forEachRemaining(schema ->
                schema.getValue().path("properties").fields().forEachRemaining(property -> {
                    if (property.getValue().path("description").asText("").isBlank()) {
                        undocumented.add(schema.getKey() + "." + property.getKey());
                    }
                }));
        Set<String> listed = allowlist("openapi-undocumented-properties.txt");

        assertThat(undocumented.stream().filter(property -> !listed.contains(property)))
                .as("New properties need @Schema(description = ...); the list is not for them")
                .isEmpty();
        assertThat(listed.stream().filter(property -> !undocumented.contains(property)))
                .as("These are described or gone: delete them from openapi-undocumented-properties.txt")
                .isEmpty();
    }

    @Test
    void everyGuardCanBeStatedInTheDocument() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("org.tornotron.echno_backend");
        Set<String> unworded = new TreeSet<>();
        for (JavaClass type : classes) {
            type.tryGetAnnotationOfType(PreAuthorize.class)
                    .ifPresent(guard -> collectIfUnworded(guard, type.getName(), unworded));
            type.getMethods().forEach(method -> method.tryGetAnnotationOfType(PreAuthorize.class)
                    .ifPresent(guard -> collectIfUnworded(guard, method.getFullName(), unworded)));
        }

        assertThat(unworded)
                .as("Add the form of this @PreAuthorize expression to AccessPhrases")
                .isEmpty();
    }

    private static Set<String> allowlist(String file) throws IOException {
        return Files.readAllLines(Path.of("src", "test", "resources", file))
                .stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static void collectIfUnworded(PreAuthorize guard, String where, Set<String> unworded) {
        if (AccessPhrases.describe(guard.value()).isEmpty()) {
            unworded.add(where + ": " + guard.value());
        }
    }

    private static List<String> ownDescription(JsonNode operation) {
        return Arrays.stream(operation.path("description").asText("").split("\n\n"))
                .map(String::trim)
                .filter(paragraph -> !paragraph.isEmpty()
                        && !paragraph.startsWith(AccessNoteCustomizer.ACCESS_PREFIX)
                        && !paragraph.startsWith(AccessNoteCustomizer.MODULE_PREFIX)
                        && !paragraph.startsWith("Deprecated: "))
                .toList();
    }
}
