package io.kestrel.example;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.example.ExampleApp.Product;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@KestrelTest(provider = ExampleAppProvider.class)
class ExampleAppTest {

  @BeforeEach
  void clearDatabase() {
    ExampleApp.clearDatabase();
  }

  @Test
  void getHello(KestrelClient client) {
    client.get("/hello").exchange().expectStatus(200).expectBody().isEqualTo("Hello, World!");
  }

  @Test
  void getHelloName(KestrelClient client) {
    client
        .get("/hello/Tester")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("Hello, Tester!");
  }

  @Test
  void getHelloNested(KestrelClient client) {
    client
        .get("/hello/nested")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("Hello from a nested route!");
  }

  @Test
  void getConfigTest(KestrelClient client) {
    client
        .get("/config-test")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("Hello from application.properties!");
  }

  @Test
  void getQueryWithParam(KestrelClient client) {
    client
        .get("/query?name=Tester")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("Hello, Tester!");
  }

  @Test
  void getQueryWithoutParam(KestrelClient client) {
    client.get("/query").exchange().expectStatus(200).expectBody().isEqualTo("Hello, stranger!");
  }

  @Test
  void getIndex(KestrelClient client) {
    client
        .get("/index.html")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "text/html")
        .expectBody()
        .contains("<h1>Welcome to Kestrel!</h1>");
  }

  @Test
  void getAssetsIndex(KestrelClient client) {
    client
        .get("/assets/index.html")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "text/html")
        .expectBody()
        .contains("<h1>Welcome to Kestrel!</h1>");
  }

  @Test
  void putHello(KestrelClient client) {
    client.put("/hello").exchange().expectStatus(200).expectBody().isEqualTo("PUT Hello, World!");
  }

  @Test
  void deleteHello(KestrelClient client) {
    client
        .delete("/hello")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("DELETE Hello, World!");
  }

  @Test
  void patchHello(KestrelClient client) {
    client
        .patch("/hello")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("PATCH Hello, World!");
  }

  @Test
  void getGroupedApiStatus(KestrelClient client) {
    client
        .get("/grouped-api/status")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("Grouped API Status: OK");
  }

  // --- Product API Tests ---

  @Test
  void postProduct(KestrelClient client) {
    String jsonBody = "{\"name\":\"Test Product\",\"price\":19.99}";
    client
        .post("/products")
        .contentType("application/json")
        .body(jsonBody)
        .exchange()
        .expectStatus(201)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .satisfies(
            product -> {
              assertThat(product.id()).isNotNull();
              assertThat(product.name()).isEqualTo("Test Product");
              assertThat(product.price()).isEqualTo(19.99);
            });
  }

  @Test
  void postProductWithCodecAndComplexCatalog(KestrelClient client) {
    client
        .post("/products")
        .body(new Product(null, "Widget", 49.50), ExampleApp.PRODUCT_CODEC)
        .exchange()
        .expectStatus(201)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .satisfies(
            product -> {
              assertThat(product.id()).isNotNull();
              assertThat(product.name()).isEqualTo("Widget");
              assertThat(product.price()).isEqualTo(49.50);
            });

    client
        .get("/products/complex")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.CATALOG_CODEC)
        .satisfies(
            catalog -> {
              assertThat(catalog).containsKeys("electronics", "books");
              assertThat(catalog.get("electronics")).hasSize(2);
              assertThat(catalog.get("books")).hasSize(1);
            });
  }

  @Test
  void getProductsEmpty(KestrelClient client) {
    client
        .get("/products")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBodyList(ExampleApp.PRODUCT_LIST_CODEC)
        .hasSize(0);
  }

  @Test
  void getProductsAfterPost(KestrelClient client) {
    String createJson = "{\"name\":\"Laptop\",\"price\":1200.00}";
    var createResponse =
        client.post("/products").contentType("application/json").body(createJson).exchange();
    createResponse.expectStatus(201);
    Product createdProduct = createResponse.expectBody(ExampleApp.PRODUCT_CODEC).get();

    var getAllResponse = client.get("/products").exchange();
    getAllResponse.expectStatus(200);
    getAllResponse.expectHeader("Content-Type", "application/json");

    var listAssertion = getAllResponse.expectBodyList(ExampleApp.PRODUCT_LIST_CODEC);
    listAssertion.hasSize(1);
    listAssertion.containsExactly(createdProduct);
  }

  @Test
  void getProductById(KestrelClient client) {
    String createJson = "{\"name\":\"Mouse\",\"price\":25.50}";
    Product createdProduct =
        client
            .post("/products")
            .contentType("application/json")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .get();

    client
        .get("/products/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .isEqualTo(createdProduct);
  }

  @Test
  void getProductByIdNotFound(KestrelClient client) {
    client
        .get("/products/9999")
        .exchange()
        .expectStatus(404)
        .expectBody(ExampleApp.ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product not found"));
  }

  @Test
  void putProduct(KestrelClient client) {
    String createJson = "{\"name\":\"Keyboard\",\"price\":75.00}";
    Product createdProduct =
        client
            .post("/products")
            .contentType("application/json")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .get();

    String updateJson = "{\"name\":\"Mechanical Keyboard\",\"price\":80.00}";
    Product updatedProduct =
        client
            .put("/products/" + createdProduct.id())
            .contentType("application/json")
            .body(updateJson)
            .exchange()
            .expectStatus(200)
            .expectHeader("Content-Type", "application/json")
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .satisfies(
                product -> {
                  assertThat(product.id()).isEqualTo(createdProduct.id());
                  assertThat(product.name()).isEqualTo("Mechanical Keyboard");
                  assertThat(product.price()).isEqualTo(80.00);
                })
            .get();

    client
        .get("/products/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .isEqualTo(updatedProduct);
  }

  @Test
  void putProductNotFound(KestrelClient client) {
    String updateJson = "{\"name\":\"Non Existent\",\"price\":1.0}";
    client
        .put("/products/9999")
        .contentType("application/json")
        .body(updateJson)
        .exchange()
        .expectStatus(404)
        .expectBody(ExampleApp.ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product not found"));
  }

  @Test
  void deleteProduct(KestrelClient client) {
    String createJson = "{\"name\":\"Monitor\",\"price\":300.00}";
    Product createdProduct =
        client
            .post("/products")
            .contentType("application/json")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .get();

    client.delete("/products/" + createdProduct.id()).exchange().expectStatus(204);

    client.get("/products/" + createdProduct.id()).exchange().expectStatus(404);
  }

  @Test
  void deleteProductNotFound(KestrelClient client) {
    client
        .delete("/products/9999")
        .exchange()
        .expectStatus(404)
        .expectBody(ExampleApp.ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product not found"));
  }

  @Test
  void getProductErrorMappedGlobally(KestrelClient client) {
    client
        .get("/products/error/999")
        .exchange()
        .expectStatus(404)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product 999 not found"));
  }

  @Test
  void postProductAcceptedWithResponseHandler(KestrelClient client) {
    client
        .post("/products/accepted")
        .body(new Product(null, "Queued Widget", 15.00), ExampleApp.PRODUCT_CODEC)
        .exchange()
        .expectStatus(202)
        .expectHeader("X-Job-ID", "job-1")
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .satisfies(
            product -> {
              assertThat(product.id()).isEqualTo(1L);
              assertThat(product.name()).isEqualTo("Queued Widget");
              assertThat(product.price()).isEqualTo(15.00);
            });
  }

  @Test
  void getProductLookupWithResultHandler(KestrelClient client) {
    Product created =
        client
            .post("/products")
            .body(new Product(null, "Lookup Item", 33.00), ExampleApp.PRODUCT_CODEC)
            .exchange()
            .expectStatus(201)
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .get();

    client
        .get("/products/lookup/" + created.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .isEqualTo(created);

    client.get("/products/lookup/9999").exchange().expectStatus(404);
  }

  @Test
  void getProductResponseFoundAndNotFound(KestrelClient client) {
    Product created =
        client
            .post("/products")
            .body(new Product(null, "Response Widget", 22.50), ExampleApp.PRODUCT_CODEC)
            .exchange()
            .expectStatus(201)
            .expectBody(ExampleApp.PRODUCT_CODEC)
            .get();

    client
        .get("/products/response/" + created.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("X-Source", "programmatic")
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .isEqualTo(created);

    client.get("/products/response/9999").exchange().expectStatus(404).expectBody().isEqualTo("");
  }

  @Test
  void getConfigInfo(KestrelClient client) {
    assertAppInfo(client, "/config/info");
    assertAppInfo(client, "/config/live");
  }

  private void assertAppInfo(KestrelClient client, String path) {
    client
        .get(path)
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ExampleApp.APP_INFO_CODEC)
        .satisfies(
            info -> {
              assertThat(info.name()).isEqualTo("Kestrel Example");
              assertThat(info.maxConnections()).isEqualTo(32);
              assertThat(info.debug()).isTrue();
              assertThat(info.timeoutMillis()).isEqualTo(500L);
              assertThat(info.tags()).containsExactly("core", "json", "static");
              assertThat(info.region()).isEqualTo("default");
            });
  }

  @Test
  void corsHandlesAllowedAndDisallowedOrigins(KestrelClient client) {
    client
        .get("/hello")
        .header("Origin", "https://app.example.com")
        .exchange()
        .expectStatus(200)
        .expectHeader("Access-Control-Allow-Origin", "https://app.example.com")
        .expectHeader("Access-Control-Allow-Credentials", "true")
        .expectHeader("Access-Control-Expose-Headers", "X-Job-ID");

    client
        .options("/products")
        .header("Origin", "https://app.example.com")
        .header("Access-Control-Request-Method", "POST")
        .header("Access-Control-Request-Headers", "Content-Type")
        .exchange()
        .expectStatus(204)
        .expectHeader("Access-Control-Allow-Origin", "https://app.example.com")
        .expectHeader("Access-Control-Max-Age", "3600");

    client
        .get("/hello")
        .header("Origin", "https://evil.example.com")
        .exchange()
        .expectStatus(200)
        .expectNoHeader("Access-Control-Allow-Origin");
  }

  @Test
  void scopedGroupExceptionOverridesGlobalWithoutAffectingSiblings(KestrelClient client) {
    client
        .get("/grouped-api/error/7")
        .exchange()
        .expectStatus(410)
        .expectBody()
        .isEqualTo("Scoped: Product 7 not found");

    client
        .get("/products/error/7")
        .exchange()
        .expectStatus(404)
        .expectHeader("Content-Type", "application/json")
        .expectBody()
        .contains("Product 7 not found");
  }

  @Test
  void problemDetailsMapStandardDomainExceptions(KestrelClient client) {
    client
        .get("/products/problem/99")
        .exchange()
        .expectProblemDetail(404)
        .hasTitle("Not Found")
        .hasDetail("Product not found: 99");

    client
        .get("/products/problem/invalid")
        .exchange()
        .expectProblemDetail(400)
        .hasTitle("Bad Request")
        .hasDetailContaining("must not be blank")
        .satisfies(problem -> assertThat(problem.extensions()).containsKey("violations"));
  }

  @Test
  void validatedProductEndpointAcceptsValidAndRejectsInvalid(KestrelClient client) {
    client
        .post("/products/validated")
        .body("{\"name\":\"Monitor\",\"price\":299.0}")
        .exchange()
        .expectStatus(201)
        .expectBody(ExampleApp.PRODUCT_CODEC)
        .satisfies(p -> assertThat(p.name()).isEqualTo("Monitor"));

    client
        .post("/products/validated")
        .body("{\"name\":\"\",\"price\":-1.0}")
        .exchange()
        .expectProblemDetail(400)
        .hasTitle("Bad Request")
        .satisfies(problem -> assertThat(problem.extensions()).containsKey("violations"));
  }

  @Test
  void observabilityEndpointsAndTraceContextWork(KestrelClient client) {
    String healthBody =
        client.get("/observe/health/ready").exchange().expectStatus(200).expectBody().get();
    assertThat(healthBody)
        .contains("\"status\":\"UP\"")
        .contains("\"catalog\"")
        .contains("\"database\"");

    client.get("/observe/metrics").exchange().expectStatus(200).expectBody().contains("# TYPE");

    client
        .get("/trace")
        .header("X-Trace-Id", "example-trace-123")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("example-trace-123");

    String generated = client.get("/trace").exchange().expectStatus(200).expectBody().get();
    assertThat(generated).matches("[0-9a-f]{32}");

    client
        .get("/products/trace")
        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
  }

  @Test
  void inspectRouteAndScopedFilterWork(KestrelClient client) {
    client
        .get("/inspect")
        .header("X-Client", "mobile")
        .header("Cookie", "session=abc-123")
        .exchange()
        .expectStatus(200)
        .expectHeader("X-Inspect-Filter", "active")
        .expectBody()
        .isEqualTo("GET:/inspect:mobile:abc-123");

    client.get("/hello").exchange().expectStatus(200).expectNoHeader("X-Inspect-Filter");
  }

  @Test
  void jdbcNotesCrudWorks(KestrelClient client) {
    NoteRoutes.NoteResponse created =
        client
            .post("/notes")
            .body("{\"title\":\"Jdbc Note\",\"body\":\"Stored in H2\"}")
            .exchange()
            .expectStatus(201)
            .expectBody(NoteRoutes.NOTE_CODEC)
            .get();
    assertThat(created.title()).isEqualTo("Jdbc Note");
    assertThat(created.body()).isEqualTo("Stored in H2");

    client
        .get("/notes/" + created.id())
        .exchange()
        .expectStatus(200)
        .expectBody(NoteRoutes.NOTE_CODEC)
        .satisfies(n -> assertThat(n.title()).isEqualTo("Jdbc Note"));

    client
        .get("/notes")
        .exchange()
        .expectStatus(200)
        .expectBodyList(NoteRoutes.NOTE_LIST_CODEC)
        .satisfies(
            list -> assertThat(list).anySatisfy(n -> assertThat(n.id()).isEqualTo(created.id())));

    client.delete("/notes/" + created.id()).exchange().expectStatus(204);
    client.get("/notes/" + created.id()).exchange().expectStatus(404);
  }

  @Test
  void securityJwtRbacAndPermissionsWorkEndToEnd(KestrelClient client) throws Exception {
    client
        .get("/secure/me")
        .exchange()
        .expectStatus(401)
        .expectHeader("WWW-Authenticate", "Bearer");

    String viewerToken = mintJwt("alice", "VIEWER");
    String adminToken = mintJwt("boss", "ADMIN");

    client
        .get("/secure/me")
        .bearerToken(viewerToken)
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("alice");
    client.get("/secure/admin").bearerToken(viewerToken).exchange().expectStatus(403);
    client
        .get("/secure/admin")
        .bearerToken(adminToken)
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("admin:boss");
    client.get("/secure/orders").bearerToken(viewerToken).exchange().expectStatus(200);
    client.post("/secure/orders").bearerToken(viewerToken).exchange().expectStatus(403);
    client.post("/secure/orders").bearerToken(adminToken).exchange().expectStatus(200);
  }

  @Test
  void shouldPassProgrammaticGuardrails() {
    io.kestrel.testing.KestrelGuardrails.check("io.kestrel.example");
  }

  @Test
  void openApiEndpointsAndSwaggerUiWork(KestrelClient client) {
    String json = client.get("/openapi.json").exchange().expectStatus(200).expectBody().get();
    assertThat(json)
        .contains("\"openapi\": \"3.1.0\"")
        .contains("\"title\": \"Kestrel Example API\"");
    String yaml = client.get("/openapi.yaml").exchange().expectStatus(200).expectBody().get();
    assertThat(yaml).contains("openapi: \"3.1.0\"").contains("title: Kestrel Example API");
    client.get("/openapi").exchange().expectStatus(200).expectBody().contains("SwaggerUIBundle");
  }

  private static String mintJwt(String subject, String role) throws Exception {
    var enc = java.util.Base64.getUrlEncoder().withoutPadding();
    String header =
        enc.encodeToString("{\"alg\":\"HS256\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    String payload =
        enc.encodeToString(
            ("{\"sub\":\"" + subject + "\",\"roles\":[\"" + role + "\"]}")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    String input = header + "." + payload;
    javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
    mac.init(
        new javax.crypto.spec.SecretKeySpec(
            SecureRoutes.DEV_JWT_SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            "HmacSHA256"));
    return input
        + "."
        + enc.encodeToString(mac.doFinal(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }
}
