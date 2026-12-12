package io.kestrel.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kestrel.HttpMethod;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class OpenApiRenderingAndValidationTest {

  @Test
  void rejectsDuplicateOperationsAndDuplicateResponseStatusCodes() {
    OpenApiOperation op = OpenApiOperation.builder(HttpMethod.GET, "/items").build();
    OpenApiDocument.Builder docBuilder = OpenApiDocument.builder("API", "1.0.0").addOperation(op);
    assertThatThrownBy(
            () ->
                docBuilder.addOperation(OpenApiOperation.builder(HttpMethod.GET, "/items").build()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Duplicate OpenAPI operation");

    OpenApiOperation.Builder opBuilder =
        OpenApiOperation.builder(HttpMethod.POST, "/items")
            .addResponse(new OpenApiResponse(201, "Created", null, null));
    assertThatThrownBy(
            () -> opBuilder.addResponse(new OpenApiResponse(201, "Duplicate", null, null)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Duplicate OpenAPI response statusCode");
  }

  @Test
  void yamlEscapesControlCharsAndYaml11KeywordsAndPreservesRefSiblings() {
    OpenApiSchema refWithSiblings =
        OpenApiSchema.ref("Address").description("yes").example("ctrl\u0007bell\non");
    OpenApiSchema nullableRef = OpenApiSchema.ref("Address").nullable().description("no");

    OpenApiDocument doc =
        OpenApiDocument.builder("API", "1.0.0")
            .addSchema("Address", OpenApiSchema.string())
            .addSchema("Holder", refWithSiblings)
            .addSchema("NullableHolder", nullableRef)
            .addOperation(
                OpenApiOperation.builder(HttpMethod.GET, "/test")
                    .summary("off")
                    .description(".inf")
                    .build())
            .build();

    String yaml = doc.toYaml();
    assertThat(yaml)
        .contains("summary: \"off\"")
        .contains("description: \".inf\"")
        .contains("description: \"yes\"")
        .contains("example: \"ctrl\\u0007bell\\non\"")
        .contains("description: \"no\"");

    String json = doc.toJson();
    assertThat(json)
        .contains("\"$ref\": \"#/components/schemas/Address\"")
        .contains("\"description\": \"yes\"")
        .contains("\"oneOf\"")
        .contains("\"description\": \"no\"");
  }

  @Test
  void openApiUiPinsExactCdnVersionsAndEscapesJsLineTerminators() {
    String swaggerHtml = OpenApiUi.SWAGGER_UI.renderHtml("API", "/openapi.json'\u2028alert(1)");
    assertThat(swaggerHtml)
        .contains("https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui.css")
        .contains("https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui-bundle.js")
        .contains("crossorigin=\"anonymous\"")
        .contains("\\u2028")
        .doesNotContain("\u2028");

    String scalarHtml = OpenApiUi.SCALAR.renderHtml("API", "/openapi.json");
    assertThat(scalarHtml)
        .contains("https://cdn.jsdelivr.net/npm/@scalar/api-reference@1.25.120/")
        .contains("crossorigin=\"anonymous\"");
  }
}
