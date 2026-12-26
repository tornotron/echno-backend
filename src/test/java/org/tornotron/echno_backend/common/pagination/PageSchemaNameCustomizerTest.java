package org.tornotron.echno_backend.common.pagination;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PageSchemaNameCustomizerTest {

    private static final String REF = "#/components/schemas/";

    @Test
    void publishesEachEnvelopeUnderItsOldPageNameAndRepointsTheReferences() {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        schemas.put("EmployeeDto", new ObjectSchema());
        schemas.put("PageResponseEmployeeDto", new ObjectSchema()
                .addProperty("content", new ArraySchema().items(new Schema<>().$ref(REF + "EmployeeDto"))));
        schemas.put("Holder", new ObjectSchema()
                .addProperty("inner", new Schema<>().$ref(REF + "PageResponseEmployeeDto")));
        OpenAPI openApi = new OpenAPI()
                .components(new Components().schemas(schemas))
                .paths(new Paths().addPathItem("/employees", new PathItem().get(new Operation()
                        .responses(new ApiResponses().addApiResponse("200", new ApiResponse()
                                .content(new Content().addMediaType("*/*", new MediaType()
                                        .schema(new Schema<>().$ref(REF + "PageResponseEmployeeDto")))))))));

        new PageSchemaNameCustomizer().customise(openApi);

        assertThat(openApi.getComponents().getSchemas())
                .containsKeys("PageEmployeeDto", "EmployeeDto", "Holder")
                .doesNotContainKey("PageResponseEmployeeDto");
        assertThat(((Schema<?>) openApi.getComponents().getSchemas().get("Holder")).getProperties()
                .get("inner").get$ref()).isEqualTo(REF + "PageEmployeeDto");
        assertThat(openApi.getPaths().get("/employees").getGet().getResponses().get("200")
                .getContent().get("*/*").getSchema().get$ref()).isEqualTo(REF + "PageEmployeeDto");
    }

    @Test
    void leavesAnEnvelopeAloneWhenItsOldNameIsTaken() {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        schemas.put("PageResponseThing", new ObjectSchema());
        schemas.put("PageThing", new ObjectSchema());
        OpenAPI openApi = new OpenAPI().components(new Components().schemas(schemas));

        new PageSchemaNameCustomizer().customise(openApi);

        assertThat(openApi.getComponents().getSchemas()).containsKeys("PageResponseThing", "PageThing");
    }
}
