package org.tornotron.echno_backend.common.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

/**
 * Describes the parameters no handler has described, from {@link ParameterDescriptions}.
 */
@Component
public class ParameterDescriptionCustomizer implements OpenApiCustomizer {

    @Override
    public void customise(OpenAPI openApi) {
        if (openApi.getPaths() == null) {
            return;
        }
        openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            if (operation.getParameters() == null) {
                return;
            }
            for (Parameter parameter : operation.getParameters()) {
                if (parameter.getDescription() == null || parameter.getDescription().isBlank()) {
                    ParameterDescriptions.describe(method.name(), path, parameter.getIn(), parameter.getName(),
                                    Boolean.TRUE.equals(parameter.getRequired()))
                            .ifPresent(parameter::setDescription);
                }
            }
        }));
    }
}
