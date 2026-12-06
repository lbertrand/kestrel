package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.security.Authenticator;
import io.kestrel.security.Principal;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = ComposedRoutes.class)
class CrossFeatureCompositionTest {

  private static final JsonCodec<ShowcaseEvent> EVENT_CODEC = JsonCodec.of(ShowcaseEvent.class);

  @MockBean
  Authenticator mockAuth =
      req -> req.header("X-Test-User").map(user -> Principal.builder(user).role("VIEWER").build());

  @BeforeEach
  void reset() {
    ComposedRoutes.resetExecutionCount();
  }

  @Test
  void generatedFilterRegistrationOrderIsCanonical() throws Exception {
    String source =
        Files.readString(
            Path.of(
                "target/generated-sources/annotations/io/kestrel/example/aot/"
                    + "ExampleAotApp_AotApplication.java"));
    String filterSection = source.substring(source.indexOf("public Kestrel createApp()"));
    int accessLogIdx = filterSection.indexOf("builder.filter(AccessLogFilter.defaults())");
    int securityIdx = filterSection.indexOf("builder.exceptionMapper(Security.exceptionMapper())");
    int compressionIdx = filterSection.indexOf("builder.filter(CompressionFilter.builder()");
    int conditionalGetIdx = filterSection.indexOf("builder.filter(ConditionalGetFilter.builder()");
    int userFilterIdx = filterSection.indexOf("builder.filter(\"/inspect\",");

    assertThat(accessLogIdx).isGreaterThan(-1);
    assertThat(securityIdx).isGreaterThan(accessLogIdx);
    assertThat(compressionIdx).isGreaterThan(securityIdx);
    assertThat(conditionalGetIdx).isGreaterThan(compressionIdx);
    assertThat(userFilterIdx).isGreaterThan(conditionalGetIdx);
  }

  @Test
  void generatedRouteGuardNestingIsCanonical() throws Exception {
    String source =
        Files.readString(
            Path.of(
                "target/generated-sources/annotations/io/kestrel/example/aot/"
                    + "ComposedRoutes_RouteProvider.java"));
    int postOrdersIdx = source.indexOf("\"/composed/orders\"");
    assertThat(postOrdersIdx).isGreaterThan(-1);
    String handlerSlice = source.substring(postOrdersIdx);

    int securityIdx = handlerSlice.indexOf("SecurityContext.require()");
    int rateLimitIdx = handlerSlice.indexOf("enforceOrThrow");
    int idempotencyIdx = handlerSlice.indexOf("IdempotencyFilter.builder");
    int bulkheadIdx = handlerSlice.indexOf("executeVoid");
    int validationIdx = handlerSlice.indexOf("CreateOrderRequest_Validator");

    assertThat(securityIdx).isGreaterThan(-1);
    assertThat(rateLimitIdx).isGreaterThan(securityIdx);
    assertThat(idempotencyIdx).isGreaterThan(rateLimitIdx);
    assertThat(bulkheadIdx).isGreaterThan(idempotencyIdx);
    assertThat(validationIdx).isGreaterThan(bulkheadIdx);
  }

  @Test
  void authenticatedRateLimitedIdempotentRouteComposition(KestrelClient client) {
    String validBody = "{\"orderId\":\"c-1\",\"item\":\"coffee\"}";

    // Unauthenticated request fails with 401 before rate limit or idempotency claim
    client
        .post("/composed/orders")
        .header("Idempotency-Key", "comp-1")
        .body(validBody)
        .exchange()
        .expectStatus(401);
    assertThat(ComposedRoutes.executionCount()).isZero();

    // Authenticated alice executes and populates idempotency store
    client
        .post("/composed/orders")
        .header("X-Test-User", "alice")
        .header("Idempotency-Key", "comp-1")
        .body(validBody)
        .exchange()
        .expectStatus(201)
        .expectBody(EVENT_CODEC)
        .satisfies(ev -> assertThat(ev.payload()).isEqualTo("alice:coffee"));
    assertThat(ComposedRoutes.executionCount()).isEqualTo(1);

    // Authenticated alice replay returns cached 201 without re-executing controller
    client
        .post("/composed/orders")
        .header("X-Test-User", "alice")
        .header("Idempotency-Key", "comp-1")
        .body(validBody)
        .exchange()
        .expectStatus(201)
        .expectHeader("Idempotency-Replayed", "true");
    assertThat(ComposedRoutes.executionCount()).isEqualTo(1);

    // Authenticated bob with same Idempotency-Key executes independently (Principal::subject scope)
    client
        .post("/composed/orders")
        .header("X-Test-User", "bob")
        .header("Idempotency-Key", "comp-1")
        .body(validBody)
        .exchange()
        .expectStatus(201)
        .expectNoHeader("Idempotency-Replayed")
        .expectBody(EVENT_CODEC)
        .satisfies(ev -> assertThat(ev.payload()).isEqualTo("bob:coffee"));
    assertThat(ComposedRoutes.executionCount()).isEqualTo(2);

    // Invalid payload rejected by @Valid without incrementing executionCount
    client
        .post("/composed/orders")
        .header("X-Test-User", "alice")
        .header("Idempotency-Key", "comp-invalid")
        .body("{\"orderId\":\"\",\"item\":\"\"}")
        .exchange()
        .expectStatus(400);
    assertThat(ComposedRoutes.executionCount()).isEqualTo(2);
  }

  @Test
  void cacheControlOnlyAppliedOn2xx(KestrelClient client) {
    client
        .get("/composed/items/ok")
        .exchange()
        .expectStatus(200)
        .expectHeader("Cache-Control", "public, max-age=60")
        .expectBody()
        .isEqualTo("found:ok");

    client
        .get("/composed/items/missing")
        .exchange()
        .expectStatus(404)
        .expectNoHeader("Cache-Control")
        .expectBody()
        .isEqualTo("missing");
  }
}
