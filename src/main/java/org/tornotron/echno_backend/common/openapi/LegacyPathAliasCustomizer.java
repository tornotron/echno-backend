package org.tornotron.echno_backend.common.openapi;

import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Marks each old camelCase path that is kept as a second mapping beside its hyphenated
 * replacement as deprecated, and gives its operations ids of their own.
 *
 * <p>API paths use lowercase words joined by hyphens (#916). A path that clients already call is
 * renamed by mapping the handler to both paths, so released clients keep working while they move.
 * Both paths come out of the same handler, so springdoc describes them with the same operation id,
 * which a generated client cannot tell apart, and nothing in the document says which one to use.
 * This finds every path whose hyphenated form is also in the document, marks its operations
 * deprecated, points the description at the replacement and suffixes the operation id with
 * {@value #ID_SUFFIX}. The old mappings go once the clients call only the new paths.
 */
@Component
public class LegacyPathAliasCustomizer implements OpenApiCustomizer {

    static final String ID_SUFFIX = "_legacyPath";

    private static final Pattern CAMEL_HUMP = Pattern.compile("(?<=[a-z0-9])([A-Z])");

    @Override
    public void customise(OpenAPI openApi) {
        Paths paths = openApi.getPaths();
        if (paths == null) {
            return;
        }
        paths.forEach((path, item) -> {
            String replacement = hyphenated(path);
            if (!replacement.equals(path) && paths.containsKey(replacement)) {
                deprecate(item, replacement, paths.get(replacement));
            }
        });
    }

    /** The path with each literal segment's camelCase humps turned into hyphenated words. */
    public static String hyphenated(String path) {
        return Arrays.stream(path.split("/", -1))
                .map(segment -> segment.startsWith("{")
                        ? segment
                        : CAMEL_HUMP.matcher(segment).replaceAll(hump -> "-" + hump.group(1).toLowerCase(Locale.ROOT)))
                .collect(Collectors.joining("/"));
    }

    private static void deprecate(PathItem item, String replacement, PathItem replacementItem) {
        Map<PathItem.HttpMethod, Operation> current = replacementItem.readOperationsMap();
        for (Map.Entry<PathItem.HttpMethod, Operation> entry : item.readOperationsMap().entrySet()) {
            Operation original = entry.getValue();
            // Copied only if the replacement path holds the same object, so marking one leaves the other.
            Operation alias = current.get(entry.getKey()) == original
                    ? Json31.mapper().convertValue(original, Operation.class)
                    : original;
            alias.setDeprecated(true);
            if (alias.getOperationId() != null) {
                alias.setOperationId(alias.getOperationId() + ID_SUFFIX);
            }
            String note = "Deprecated: the old path of `" + replacement + "`, kept for released clients. "
                    + "Call that path instead.";
            alias.setDescription(alias.getDescription() == null || alias.getDescription().isBlank()
                    ? note : note + "\n\n" + alias.getDescription());
            item.operation(entry.getKey(), alias);
        }
    }
}
