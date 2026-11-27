package io.kestrel.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kestrel.HttpMethod;
import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

class OpenApiRouteTest {

  @Test
  void servesJsonYamlAndSwaggerUiEndpoints() {
    OpenApiDocument doc =
        OpenApiDocument.builder("Pet API", "1.0.0")
            .addOperation(
                OpenApiOperation.builder(HttpMethod.GET, "/pets")
                    .summary("List pets")
                    .addResponse(
                        new OpenApiResponse(
                            200,
                            "Pets",
                            "application/json",
                            OpenApiSchema.array(OpenApiSchema.string())))
                    .build())
            .build();

    OpenApi openApi =
        OpenApi.of(doc)
            .jsonPath("/spec/openapi.json")
            .yamlPath("/spec/openapi.yaml")
            .ui(OpenApiUi.SWAGGER_UI)
            .uiPath("/docs");

    assertThat(openApi.jsonPath()).isEqualTo("/spec/openapi.json");
    assertThat(openApi.yamlPath()).isEqualTo("/spec/openapi.yaml");
    assertThat(openApi.ui()).isEqualTo(OpenApiUi.SWAGGER_UI);
    assertThat(openApi.uiPath()).isEqualTo("/docs");

    Kestrel server = Kestrel.create().port(0).routes(openApi).start();
    try {
      KestrelClient client = new KestrelClient(server.actualPort());
      String json =
          client
              .get("/spec/openapi.json")
              .exchange()
              .expectStatus(200)
              .expectHeader("Content-Type", "application/json; charset=utf-8")
              .expectBody()
              .get();
      assertThat(json).contains("\"openapi\": \"3.1.0\"").contains("\"title\": \"Pet API\"");

      String yaml =
          client
              .get("/spec/openapi.yaml")
              .exchange()
              .expectStatus(200)
              .expectHeader("Content-Type", "application/yaml; charset=utf-8")
              .expectBody()
              .get();
      assertThat(yaml).contains("openapi: \"3.1.0\"").contains("title: Pet API");

      String docsHtml =
          client
              .get("/docs")
              .exchange()
              .expectStatus(200)
              .expectHeader("Content-Type", "text/html; charset=utf-8")
              .expectHeader("X-Content-Type-Options", "nosniff")
              .expectBody()
              .get();
      assertThat(docsHtml).contains("SwaggerUIBundle").contains("/spec/openapi.json");
    } finally {
      server.stop();
    }
  }

  @Test
  void servesScalarUiAndLoadsClasspathResources() {
    OpenApi scalarOpenApi =
        OpenApi.fromClasspath("openapi-fixture.json", "openapi-fixture.yaml", "Fixture <API>")
            .ui(OpenApiUi.SCALAR);

    Kestrel server = Kestrel.create().port(0).routes(scalarOpenApi).start();
    try {
      KestrelClient client = new KestrelClient(server.actualPort());
      client.get("/openapi.json").exchange().expectStatus(200).expectBody().contains("Fixture API");
      client
          .get("/openapi.yaml")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .contains("title: Fixture API");
      String html = client.get("/openapi").exchange().expectStatus(200).expectBody().get();
      assertThat(html).contains("@scalar/api-reference").contains("Fixture &lt;API&gt;");
    } finally {
      server.stop();
    }
  }

  @Test
  void disablesUiWhenNoneAndRejectsInvalidOpenApiConfigurations() {
    OpenApi api = OpenApi.fromPreRendered("Spec", "{\"openapi\":\"3.1.0\"}", "openapi: 3.1.0\n");
    Kestrel server = Kestrel.create().port(0).routes(api).start();
    try {
      KestrelClient client = new KestrelClient(server.actualPort());
      client.get("/openapi.json").exchange().expectStatus(200);
      client.get("/openapi").exchange().expectStatus(404);
    } finally {
      server.stop();
    }

    assertThatThrownBy(() -> OpenApi.fromPreRendered(" ", "{}", "openapi: 3.1.0"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApi.fromPreRendered("Spec", " ", "openapi: 3.1.0"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApi.fromPreRendered("Spec", "{}", " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApi.fromClasspath("missing.json", "missing.yaml", "Spec"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("missing.json");
    assertThatThrownBy(() -> api.jsonPath("no-slash")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> api.jsonPath("/openapi.yaml"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> api.yamlPath("/openapi.json"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> api.ui(OpenApiUi.SWAGGER_UI).uiPath("/openapi.json"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
