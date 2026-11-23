package io.kestrel.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Kestrel;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

class ObservabilityIntegrationTest {

  @Test
  void exposesHealthSubEndpointsMetricsAndTraceContext() throws Exception {
    AtomicBoolean ready = new AtomicBoolean(true);
    Kestrel server =
        Kestrel.create()
            .port(0)
            .feature(
                Observability.defaults()
                    .livenessCheck("alive", () -> HealthResult.up(Map.of("ok", true, "workers", 4)))
                    .readinessCheck(
                        "catalog",
                        () ->
                            ready.get()
                                ? HealthResult.up(Map.of("count", 100L))
                                : HealthResult.down("reloading"))
                    .startupCheck("bootstrap", () -> HealthResult.warning(Map.of("stage", "warm"))))
            .routes(
                router ->
                    router.get(
                        "/trace",
                        (req, res) ->
                            res.ok(
                                req.traceId()
                                    + "|"
                                    + req.traceContext().orElseThrow().parentSpanId())))
            .start();

    try {
      KestrelClient client = new KestrelClient(server.actualPort());

      String healthBody =
          client.get("/observe/health").exchange().expectStatus(200).expectBody().get();
      assertThat(healthBody)
          .contains("\"status\":\"UP\"")
          .contains("\"catalog\"")
          .contains("\"alive\"");

      client
          .get("/observe/health/live")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .contains("\"alive\"");
      client
          .get("/observe/health/ready")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .contains("\"catalog\"");
      client
          .get("/observe/health/started")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .contains("\"bootstrap\"");

      ready.set(false);
      String downBody =
          client.get("/observe/health/ready").exchange().expectStatus(503).expectBody().get();
      assertThat(downBody).contains("\"status\":\"DOWN\"").contains("reloading");

      client.get("/observe/metrics").exchange().expectStatus(200).expectBody().contains("# TYPE");

      client
          .get("/trace")
          .header(
              HttpHeaderNames.TRACEPARENT,
              "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
          .exchange()
          .expectStatus(200)
          .expectBody()
          .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736|00f067aa0ba902b7");

      try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
          String traceId = "vt-req-" + i;
          results.add(
              executor.submit(
                  () ->
                      client
                          .get("/trace")
                          .header(HttpHeaderNames.X_TRACE_ID, traceId)
                          .exchange()
                          .expectStatus(200)
                          .expectBody()
                          .get()));
        }
        for (int i = 0; i < 20; i++) {
          assertThat(results.get(i).get()).isEqualTo("vt-req-" + i + "|null");
        }
      }
    } finally {
      server.stop();
    }
  }

  @Test
  void supportsCustomEndpointAndDisablingObservers() {
    Kestrel customEndpointServer =
        Kestrel.create()
            .port(0)
            .feature(
                Observability.defaults()
                    .endpoint("/status")
                    .systemHealthChecks(true)
                    .healthDetails(false)
                    .metrics(false)
                    .tracing(false))
            .start();

    try {
      KestrelClient client = new KestrelClient(customEndpointServer.actualPort());
      client.get("/status/health").exchange().expectStatus(204);
      client.get("/status/metrics").exchange().expectStatus(404);
      client.get("/observe/health").exchange().expectStatus(404);
    } finally {
      customEndpointServer.stop();
    }

    Kestrel metricsOnlyServer =
        Kestrel.create()
            .port(0)
            .feature(Observability.defaults().health(false).tracing(false))
            .start();

    try {
      KestrelClient client = new KestrelClient(metricsOnlyServer.actualPort());
      client.get("/observe/health").exchange().expectStatus(404);
      client.get("/observe/metrics").exchange().expectStatus(200);
    } finally {
      metricsOnlyServer.stop();
    }
  }
}
