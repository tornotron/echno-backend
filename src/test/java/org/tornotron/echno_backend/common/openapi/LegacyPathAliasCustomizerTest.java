package org.tornotron.echno_backend.common.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyPathAliasCustomizerTest {

    private final LegacyPathAliasCustomizer customizer = new LegacyPathAliasCustomizer();

    @Test
    void hyphenatesLiteralSegmentsAndLeavesPathVariablesAlone() {
        assertThat(LegacyPathAliasCustomizer.hyphenated(
                "/api/v1/attachment/web/entityId/{entityId}/entityType/{entityType}"))
                .isEqualTo("/api/v1/attachment/web/entity-id/{entityId}/entity-type/{entityType}");
        assertThat(LegacyPathAliasCustomizer.hyphenated("/api/v1/leave-requests/{id}"))
                .isEqualTo("/api/v1/leave-requests/{id}");
    }

    @Test
    void anOldPathBesideItsReplacementIsMarkedDeprecatedUnderAnIdOfItsOwn() {
        Operation shared = new Operation().operationId("TaskControllerWeb_readAllTasksForProject")
                .description("Returns every task belonging to the given project.");
        OpenAPI openApi = new OpenAPI().paths(new Paths()
                .addPathItem("/api/v1/tasks/web/project-id/{projectId}", new PathItem().get(shared))
                .addPathItem("/api/v1/tasks/web/projectId/{projectId}", new PathItem().get(shared)));

        customizer.customise(openApi);

        Operation current = openApi.getPaths().get("/api/v1/tasks/web/project-id/{projectId}").getGet();
        Operation alias = openApi.getPaths().get("/api/v1/tasks/web/projectId/{projectId}").getGet();
        assertThat(current.getDeprecated()).isNull();
        assertThat(current.getOperationId()).isEqualTo("TaskControllerWeb_readAllTasksForProject");
        assertThat(alias.getDeprecated()).isTrue();
        assertThat(alias.getOperationId()).isEqualTo("TaskControllerWeb_readAllTasksForProject_legacyPath");
        assertThat(alias.getDescription())
                .startsWith("Deprecated: the old path of `/api/v1/tasks/web/project-id/{projectId}`")
                .endsWith("Returns every task belonging to the given project.");
    }

    @Test
    void aCamelCasePathWithNoReplacementIsLeftAsItIs() {
        Operation operation = new Operation().operationId("Example_read");
        OpenAPI openApi = new OpenAPI().paths(new Paths()
                .addPathItem("/api/v1/example/someId/{id}", new PathItem().get(operation)));

        customizer.customise(openApi);

        assertThat(openApi.getPaths().get("/api/v1/example/someId/{id}").getGet().getDeprecated()).isNull();
    }
}
