package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.ServiceLoader;

import io.kestrel.KestrelApplication;
import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.example.aot.ConfigRoutes.AppInfoView;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@KestrelAotTest
class ExampleAotAppTest {

  private static final JsonCodec<Product> PRODUCT_CODEC = JsonCodec.of(Product.class);
  private static final JsonCodec<List<Product>> PRODUCT_LIST_CODEC =
      JsonCodec.listOf(Product.class);
  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);
  private static final JsonCodec<AppInfoView> APP_INFO_CODEC = JsonCodec.of(AppInfoView.class);

  @BeforeEach
  void clearState() {
    ApiRoutes.clearProducts();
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
        .body(jsonBody)
        .exchange()
        .expectStatus(201)
        .expectHeader("Content-Type", "application/json")
        .expectBody(PRODUCT_CODEC)
        .satisfies(
            product -> {
              assertThat(product.id()).isNotNull();
              assertThat(product.name()).isEqualTo("Test Product");
              assertThat(product.price()).isEqualTo(19.99);
            });
  }

  @Test
  void getProductsEmpty(KestrelClient client) {
    client
        .get("/products")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBodyList(PRODUCT_LIST_CODEC)
        .hasSize(0);
  }

  @Test
  void getProductsAfterPost(KestrelClient client) {
    String createJson = "{\"name\":\"Laptop\",\"price\":1200.00}";
    var createResponse = client.post("/products").body(createJson).exchange();
    createResponse.expectStatus(201);
    Product createdProduct = createResponse.expectBody(PRODUCT_CODEC).get();

    var getAllResponse = client.get("/products").exchange();
    getAllResponse.expectStatus(200);
    getAllResponse.expectHeader("Content-Type", "application/json");

    var listAssertion = getAllResponse.expectBodyList(PRODUCT_LIST_CODEC);
    listAssertion.hasSize(1);
    listAssertion.containsExactly(createdProduct);
  }

  @Test
  void getProductById(KestrelClient client) {
    String createJson = "{\"name\":\"Mouse\",\"price\":25.50}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(PRODUCT_CODEC)
            .get();

    client
        .get("/products/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(PRODUCT_CODEC)
        .isEqualTo(createdProduct);
  }

  @Test
  void getProductByIdNotFound(KestrelClient client) {
    client.get("/products/9999").exchange().expectStatus(404);
  }

  @Test
  void putProduct(KestrelClient client) {
    String createJson = "{\"name\":\"Keyboard\",\"price\":75.00}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(PRODUCT_CODEC)
            .get();

    String updateJson = "{\"name\":\"Mechanical Keyboard\",\"price\":80.00}";
    Product updatedProduct =
        client
            .put("/products/" + createdProduct.id())
            .body(updateJson)
            .exchange()
            .expectStatus(200)
            .expectHeader("Content-Type", "application/json")
            .expectBody(PRODUCT_CODEC)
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
        .expectBody(PRODUCT_CODEC)
        .isEqualTo(updatedProduct);
  }

  @Test
  void putProductNotFound(KestrelClient client) {
    String updateJson = "{\"name\":\"Non Existent\",\"price\":1.0}";
    client.put("/products/9999").body(updateJson).exchange().expectStatus(404);
  }

  @Test
  void deleteProduct(KestrelClient client) {
    String createJson = "{\"name\":\"Monitor\",\"price\":300.00}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(PRODUCT_CODEC)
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
        .expectBody(ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product not found"));
  }

  @Test
  void getProductErrorMappedGlobally(KestrelClient client) {
    client
        .get("/products/error/999")
        .exchange()
        .expectStatus(404)
        .expectHeader("Content-Type", "application/json")
        .expectBody(ERROR_CODEC)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product 999 not found"));
  }

  @Test
  void postProductAcceptedWithResponse(KestrelClient client) {
    String jsonBody = "{\"name\":\"Queued Product\",\"price\":29.99}";
    client
        .post("/products/accepted")
        .body(jsonBody)
        .exchange()
        .expectStatus(202)
        .expectHeader("X-Job-ID", "job-1")
        .expectHeader("Content-Type", "application/json")
        .expectBody(PRODUCT_CODEC)
        .satisfies(
            product -> {
              assertThat(product.id()).isEqualTo(1L);
              assertThat(product.name()).isEqualTo("Queued Product");
              assertThat(product.price()).isEqualTo(29.99);
            });
  }

  @Test
  void getProductResponseFoundAndNotFound(KestrelClient client) {
    Product createdProduct =
        client
            .post("/products")
            .body("{\"name\":\"Response Item\",\"price\":12.50}")
            .exchange()
            .expectStatus(201)
            .expectBody(PRODUCT_CODEC)
            .get();

    client
        .get("/products/response/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("X-Source", "aot")
        .expectHeader("Content-Type", "application/json")
        .expectBody(PRODUCT_CODEC)
        .isEqualTo(createdProduct);

    client.get("/products/response/9999").exchange().expectStatus(404).expectBody().isEqualTo("");
  }

  @Test
  void getEmptyResponse(KestrelClient client) {
    client
        .get("/products/empty-response")
        .exchange()
        .expectStatus(202)
        .expectHeader("X-Empty", "true")
        .expectBody()
        .isEqualTo("");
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
  void getTestTxt(KestrelClient client) {
    client.get("/test.txt").exchange().expectStatus(200).expectBody().isEqualTo("hello world");
  }

  @Test
  void discoversGeneratedKestrelApplication() {
    List<KestrelApplication> apps =
        ServiceLoader.load(KestrelApplication.class).stream()
            .map(ServiceLoader.Provider::get)
            .toList();
    assertThat(apps).hasSize(1);
    assertThat(apps.getFirst()).isInstanceOf(ExampleAotApp_AotApplication.class);
  }

  @Test
  void getTypesafeConfigInfoAndExtendedValueTypes(KestrelClient client) {
    assertAppInfo(client, "/config/info");
    assertAppInfo(client, "/config/live");

    client.get("/config/value").exchange().expectStatus(200).expectBody().isEqualTo("true|500");
  }

  private void assertAppInfo(KestrelClient client, String path) {
    client
        .get(path)
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(APP_INFO_CODEC)
        .satisfies(
            info -> {
              assertThat(info.name()).isEqualTo("Kestrel AOT Example");
              assertThat(info.maxConnections()).isEqualTo(32);
              assertThat(info.debug()).isTrue();
              assertThat(info.timeoutMillis()).isEqualTo(500L);
              assertThat(info.tags()).containsExactly("aot", "zero-reflection", "java25");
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
  void scopedExceptionHandlerOverridesGlobalForHelloRoutes(KestrelClient client) {
    client
        .get("/hello/scoped-error/42")
        .exchange()
        .expectStatus(410)
        .expectBody()
        .isEqualTo("Scoped: Product 42 not found");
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
  void validatedEndpointsEnforceAotConstraints(KestrelClient client) {
    client
        .post("/products/validated")
        .body("{\"name\":\"Monitor\",\"price\":299.0}")
        .exchange()
        .expectStatus(201)
        .expectBody(PRODUCT_CODEC)
        .satisfies(p -> assertThat(p.name()).isEqualTo("Monitor"));

    client
        .post("/products/validated")
        .body("{\"name\":\"\",\"price\":-1.0}")
        .exchange()
        .expectProblemDetail(400)
        .hasTitle("Bad Request")
        .satisfies(problem -> assertThat(problem.extensions()).containsKey("violations"));

    client
        .get("/products/validated/-5")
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
        .get("/products/trace")
        .header("X-Trace-Id", "aot-trace-789")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("aot-trace-789");

    String generated =
        client.get("/products/trace").exchange().expectStatus(200).expectBody().get();
    assertThat(generated).matches("[0-9a-f]{32}");
  }

  @Test
  void jdbcNotesCrudWorks(KestrelClient client) {
    JsonCodec<NoteResponse> noteCodec = JsonCodec.of(NoteResponse.class);
    JsonCodec<List<NoteResponse>> noteListCodec = JsonCodec.listOf(NoteResponse.class);
    JsonCodec<List<NoteSummaryResponse>> summaryListCodec =
        JsonCodec.listOf(NoteSummaryResponse.class);

    NoteResponse created =
        client
            .post("/notes")
            .body("{\"title\":\"AOT Note\",\"body\":\"Stored via Repository\"}")
            .exchange()
            .expectStatus(201)
            .expectBody(noteCodec)
            .get();
    assertThat(created.title()).isEqualTo("AOT Note");
    assertThat(created.body()).isEqualTo("Stored via Repository");

    client
        .get("/notes/" + created.id())
        .exchange()
        .expectStatus(200)
        .expectBody(noteCodec)
        .satisfies(n -> assertThat(n.body()).isEqualTo("Stored via Repository"));

    client
        .get("/notes")
        .exchange()
        .expectStatus(200)
        .expectBodyList(noteListCodec)
        .satisfies(
            list -> assertThat(list).anySatisfy(n -> assertThat(n.id()).isEqualTo(created.id())));

    client
        .get("/notes/summaries")
        .exchange()
        .expectStatus(200)
        .expectBodyList(summaryListCodec)
        .satisfies(
            list ->
                assertThat(list)
                    .anySatisfy(
                        s -> {
                          assertThat(s.id()).isEqualTo(created.id());
                          assertThat(s.title()).isEqualTo("AOT Note");
                        }));

    client
        .put("/notes/" + created.id())
        .body("{\"title\":\"Updated Note\",\"body\":\"Updated Body\"}")
        .exchange()
        .expectStatus(200)
        .expectBody(noteCodec)
        .satisfies(n -> assertThat(n.title()).isEqualTo("Updated Note"));

    client.delete("/notes/" + created.id()).exchange().expectStatus(204);
    client.get("/notes/" + created.id()).exchange().expectStatus(404);
  }

  @Test
  void securityJwtRbacPermissionsAndPolicyWorkEndToEnd(KestrelClient client) throws Exception {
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
        .expectBody(JsonCodec.of(SecureProfile.class))
        .satisfies(p -> assertThat(p.subject()).isEqualTo("alice"));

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
    client.post("/secure/orders").bearerToken(adminToken).exchange().expectStatus(201);

    client.get("/secure/owners/alice").bearerToken(viewerToken).exchange().expectStatus(200);
    client.get("/secure/owners/bob").bearerToken(viewerToken).exchange().expectStatus(403);
    client.get("/secure/owners/alice").bearerToken(adminToken).exchange().expectStatus(200);
  }

  @Test
  void openApiSpecAndScalarUiAreServedEndToEnd(KestrelClient client) {
    String json = client.get("/openapi.json").exchange().expectStatus(200).expectBody().get();
    assertThat(json)
        .contains("\"openapi\": \"3.1.0\"")
        .contains("\"title\": \"Kestrel AOT Example API\"")
        .contains("\"/secure/me\"")
        .contains("\"/notes\"");
    String yaml = client.get("/openapi.yaml").exchange().expectStatus(200).expectBody().get();
    assertThat(yaml).contains("openapi: \"3.1.0\"").contains("title: Kestrel AOT Example API");
    client
        .get("/openapi")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .contains("@scalar/api-reference");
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
            SecurityFactory.DEV_JWT_SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            "HmacSHA256"));
    return input
        + "."
        + enc.encodeToString(mac.doFinal(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }
}
