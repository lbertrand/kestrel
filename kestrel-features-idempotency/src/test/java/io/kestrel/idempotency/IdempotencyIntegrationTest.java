package io.kestrel.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Kestrel;
import io.kestrel.ProblemDetail;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

class IdempotencyIntegrationTest {

  @Test
  void replaysResponsesDetectsConflictsAbandonsFailuresAndEnforcesBounds() throws Exception {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    AtomicInteger executions = new AtomicInteger();
    AtomicBoolean shouldFail = new AtomicBoolean();
    CountDownLatch slowEntered = new CountDownLatch(1);
    CountDownLatch slowRelease = new CountDownLatch(1);

    IdempotencyFilter ordersFilter =
        IdempotencyFilter.builder(store)
            .forRoute("POST", "/orders/{id}/pay")
            .ttl(Duration.ofMinutes(30))
            .maxBodyBytes(64)
            .build();
    IdempotencyFilter requiredFilter =
        IdempotencyFilter.builder(store)
            .forRoute("POST", "/required")
            .required(true)
            .headerName("X-Idem-Key")
            .build();
    IdempotencyFilter globalFilter = IdempotencyFilter.builder(store).build();

    Kestrel server =
        Kestrel.create()
            .port(0)
            .filter(ordersFilter)
            .filter(requiredFilter)
            .filter("/global/*", globalFilter)
            .routes(
                r -> {
                  r.post(
                      "/orders/{id}/pay",
                      (req, res) -> {
                        if (shouldFail.get()) {
                          throw new IllegalStateException("downstream unavailable");
                        }
                        int count = executions.incrementAndGet();
                        String id = req.pathParam("id").orElse("none");
                        String body = req.body();
                        res.header("X-Order-Run", String.valueOf(count));
                        res.status(201).send("paid:" + id + ":" + body);
                      });
                  r.post("/required", (req, res) -> res.created("ok"));
                  r.get("/global/items", (req, res) -> res.ok("list"));
                  r.post(
                      "/global/slow",
                      (req, res) -> {
                        slowEntered.countDown();
                        try {
                          slowRelease.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                        }
                        res.ok("done");
                      });
                })
            .build();
    server.start();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      KestrelClient client = new KestrelClient(server.actualPort());

      // 1. First POST executes handler
      client
          .post("/orders/42/pay")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-1")
          .body("{\"amount\":100}")
          .exchange()
          .expectStatus(201)
          .expectHeader("X-Order-Run", "1")
          .expectNoHeader(IdempotencyFilter.HEADER_REPLAYED)
          .expectBody()
          .isEqualTo("paid:42:{\"amount\":100}");
      assertThat(executions.get()).isEqualTo(1);

      // 2. Identical retry replays cached response without executing handler
      client
          .post("/orders/42/pay")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-1")
          .body("{\"amount\":100}")
          .exchange()
          .expectStatus(201)
          .expectHeader("X-Order-Run", "1")
          .expectHeader(IdempotencyFilter.HEADER_REPLAYED, "true")
          .expectBody()
          .isEqualTo("paid:42:{\"amount\":100}");
      assertThat(executions.get()).isEqualTo(1);

      // 3. Reusing same key with different payload -> 422 Unprocessable Content
      ProblemDetail mismatch =
          client
              .post("/orders/42/pay")
              .header(IdempotencyFilter.DEFAULT_HEADER, "idem-1")
              .body("{\"amount\":999}")
              .exchange()
              .expectStatus(422)
              .expectProblemDetail(422)
              .hasTitle("Unprocessable Content")
              .get();
      assertThat(mismatch.detail()).contains("different request payload");

      // 3b. Reusing same key with same body but different query string -> 422
      client
          .post("/orders/42/pay?dryRun=true")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-1")
          .body("{\"amount\":100}")
          .exchange()
          .expectStatus(422);

      // 4. Required key missing -> 400 Bad Request; present -> 201
      client.post("/required").body("x").exchange().expectStatus(400).expectProblemDetail(400);
      client.post("/required").header("X-Idem-Key", "req-1").body("x").exchange().expectStatus(201);

      // 5. Optional key missing passes through; GET passes through even with key
      client.post("/orders/7/pay").body("raw").exchange().expectStatus(201);
      client
          .get("/global/items")
          .header(IdempotencyFilter.DEFAULT_HEADER, "get-ignored")
          .exchange()
          .expectStatus(200)
          .expectNoHeader(IdempotencyFilter.HEADER_REPLAYED);

      // 6. Handler failure abandons IN_PROGRESS key so retry succeeds
      shouldFail.set(true);
      client
          .post("/orders/9/pay")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-fail")
          .body("retry")
          .exchange()
          .expectStatus(500);
      shouldFail.set(false);
      client
          .post("/orders/9/pay")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-fail")
          .body("retry")
          .exchange()
          .expectStatus(201);

      // 7. Concurrent in-flight request gets 409 Conflict
      Future<?> first =
          executor.submit(
              () ->
                  client
                      .post("/global/slow")
                      .header(IdempotencyFilter.DEFAULT_HEADER, "idem-slow")
                      .body("go")
                      .exchange()
                      .expectStatus(200));
      assertThat(slowEntered.await(5, TimeUnit.SECONDS)).isTrue();
      client
          .post("/global/slow")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-slow")
          .body("go")
          .exchange()
          .expectStatus(409)
          .expectProblemDetail(409)
          .hasTitle("Conflict");
      slowRelease.countDown();
      first.get(5, TimeUnit.SECONDS);

      // 8. Oversized body -> 413 Payload Too Large
      client
          .post("/orders/99/pay")
          .header(IdempotencyFilter.DEFAULT_HEADER, "idem-big")
          .body("x".repeat(128))
          .exchange()
          .expectStatus(413)
          .expectProblemDetail(413);
    } finally {
      server.stop();
    }
  }

  @Test
  @SuppressWarnings("NullAway")
  void validatesFilterBuilderArguments() {
    IdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    assertThatThrownBy(() -> IdempotencyFilter.builder(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).headerName(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).ttl(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).maxBodyBytes(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).forRoute(" ", "/a"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> IdempotencyFilter.builder(store).forRoute("POST", " "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void executeSupportsOptionalKeyScopeIsolationAndUnscopedReplay() {
    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().build();
    IdempotencyFilter filter = IdempotencyFilter.builder(store).build();
    AtomicInteger executions = new AtomicInteger();

    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.post(
                      "/scoped",
                      (req, res) -> {
                        String scope = req.header("X-User").orElse(null);
                        filter.execute(
                            req,
                            res,
                            scope,
                            (innerReq, innerRes) -> {
                              int n = executions.incrementAndGet();
                              innerRes.status(201).send(scope + ":" + n);
                            });
                      });
                  r.post(
                      "/unscoped",
                      (req, res) ->
                          filter.execute(
                              req,
                              res,
                              (innerReq, innerRes) ->
                                  innerRes
                                      .status(200)
                                      .send("run:" + executions.incrementAndGet())));
                })
            .build();
    server.start();
    try {
      KestrelClient client = new KestrelClient(server.actualPort());
      // Alice's first request executes
      client
          .post("/scoped")
          .header(IdempotencyFilter.DEFAULT_HEADER, "k1")
          .header("X-User", "alice")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectBody()
          .isEqualTo("alice:1");
      // Bob with the same key executes separately because keyScope differs
      client
          .post("/scoped")
          .header(IdempotencyFilter.DEFAULT_HEADER, "k1")
          .header("X-User", "bob")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectBody()
          .isEqualTo("bob:2");
      // Alice's retry replays alice:1
      client
          .post("/scoped")
          .header(IdempotencyFilter.DEFAULT_HEADER, "k1")
          .header("X-User", "alice")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectHeader(IdempotencyFilter.HEADER_REPLAYED, "true")
          .expectBody()
          .isEqualTo("alice:1");
      // Unscoped 3-arg execute replays
      client
          .post("/unscoped")
          .header(IdempotencyFilter.DEFAULT_HEADER, "u1")
          .body("{}")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .isEqualTo("run:3");
      client
          .post("/unscoped")
          .header(IdempotencyFilter.DEFAULT_HEADER, "u1")
          .body("{}")
          .exchange()
          .expectStatus(200)
          .expectHeader(IdempotencyFilter.HEADER_REPLAYED, "true")
          .expectBody()
          .isEqualTo("run:3");
    } finally {
      server.stop();
    }
  }
}
