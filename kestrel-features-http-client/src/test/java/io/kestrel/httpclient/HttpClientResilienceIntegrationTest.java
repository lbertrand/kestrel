package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Config;
import io.kestrel.concurrency.Bulkhead;
import io.kestrel.concurrency.BulkheadFullException;

import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class HttpClientResilienceIntegrationTest {

  private @Nullable HttpServer server;

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void retriesIdempotentGetOn503And429WithRetryAfterButNotDefaultPost() throws IOException {
    AtomicInteger getCalls = new AtomicInteger();
    AtomicInteger postCalls = new AtomicInteger();
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/flaky",
        exchange -> {
          int n = getCalls.incrementAndGet();
          if (n == 1) {
            exchange.getResponseHeaders().add("Retry-After", "0");
            exchange.sendResponseHeaders(429, -1);
          } else if (n == 2) {
            exchange.sendResponseHeaders(503, -1);
          } else {
            byte[] bytes = "recovered".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
              os.write(bytes);
            }
          }
          exchange.close();
        });
    server.createContext(
        "/submit",
        exchange -> {
          postCalls.incrementAndGet();
          exchange.sendResponseHeaders(503, -1);
          exchange.close();
        });
    server.start();

    String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    RetryPolicy retry =
        RetryPolicy.builder()
            .maxAttempts(3)
            .initialBackoff(Duration.ofMillis(5))
            .maxBackoff(Duration.ofMillis(20))
            .jitterFactor(0.0)
            .build();

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder().baseUrl(baseUrl).retryPolicy(retry).build())) {
      assertThat(client.get("/flaky").sendString()).isEqualTo("recovered");
      assertThat(getCalls.get()).isEqualTo(3);

      // POST is not retried by default
      assertThatThrownBy(() -> client.post("/submit").body("x").sendString())
          .isInstanceOf(HttpClientException.class)
          .satisfies(ex -> assertThat(((HttpClientException) ex).status()).isEqualTo(503));
      assertThat(postCalls.get()).isEqualTo(1);

      // Explicit per-request override enables POST retry
      RetryPolicy postRetry =
          RetryPolicy.builder()
              .maxAttempts(2)
              .initialBackoff(Duration.ofMillis(2))
              .maxBackoff(Duration.ofMillis(5))
              .jitterFactor(0.0)
              .retryNonIdempotent(true)
              .build();
      assertThatThrownBy(() -> client.post("/submit").body("x").retryPolicy(postRetry).sendString())
          .isInstanceOf(HttpClientException.class);
      assertThat(postCalls.get()).isEqualTo(3);
    }
  }

  @Test
  void circuitBreakerTripsAndBulkheadCapsConcurrentRequests() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    CountDownLatch slowEntered = new CountDownLatch(1);
    CountDownLatch slowRelease = new CountDownLatch(1);

    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/fail",
        exchange -> {
          calls.incrementAndGet();
          exchange.sendResponseHeaders(503, -1);
          exchange.close();
        });
    server.createContext(
        "/slow",
        exchange -> {
          slowEntered.countDown();
          try {
            slowRelease.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] bytes = "done".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
          }
          exchange.close();
        });
    server.start();

    String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    CircuitBreaker breaker =
        CircuitBreaker.builder("downstream")
            .failureThreshold(2)
            .openDuration(Duration.ofSeconds(30))
            .build();
    Bulkhead bulkhead = Bulkhead.of("downstream-bh", 1);

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder()
                .baseUrl(baseUrl)
                .circuitBreaker(breaker)
                .bulkhead(bulkhead)
                .build())) {
      assertThat(client.get("/fail").exchange().status()).isEqualTo(503);
      assertThat(client.get("/fail").exchange().status()).isEqualTo(503);
      assertThat(calls.get()).isEqualTo(2);

      // Circuit is now OPEN -> fails fast without hitting server
      assertThatThrownBy(() -> client.get("/fail").exchange())
          .isInstanceOf(CircuitOpenException.class);
      assertThat(calls.get()).isEqualTo(2);

      breaker.reset();
      Thread t = Thread.ofVirtual().start(() -> client.get("/slow").sendString());
      assertThat(slowEntered.await(5, TimeUnit.SECONDS)).isTrue();
      assertThatThrownBy(() -> client.get("/slow").sendString())
          .isInstanceOf(BulkheadFullException.class);
      slowRelease.countDown();
      t.join(5000);
    }
  }

  @Test
  void bindsResiliencePoliciesFromConfig() {
    Config cfg =
        Config.fromMap(
            Map.ofEntries(
                Map.entry("svc.base-url", "https://api.example.com"),
                Map.entry("svc.retry.max-attempts", "4"),
                Map.entry("svc.retry.initial-backoff", "PT0.05S"),
                Map.entry("svc.retry.max-backoff", "PT1S"),
                Map.entry("svc.retry.multiplier", "1.5"),
                Map.entry("svc.retry.jitter", "0.1"),
                Map.entry("svc.retry.retry-non-idempotent", "true"),
                Map.entry("svc.circuit-breaker.failure-threshold", "3"),
                Map.entry("svc.circuit-breaker.open-duration", "PT15S"),
                Map.entry("svc.circuit-breaker.half-open-max-calls", "2"),
                Map.entry("svc.bulkhead.max-concurrent", "12"),
                Map.entry("svc.bulkhead.max-wait", "PT0.2S")));
    HttpClientConfig resolved = HttpClientConfig.fromConfig(cfg, "svc");
    assertThat(resolved.retryPolicy()).isNotNull();
    assertThat(resolved.retryPolicy().maxAttempts()).isEqualTo(4);
    assertThat(resolved.retryPolicy().initialBackoff()).isEqualTo(Duration.ofMillis(50));
    assertThat(resolved.retryPolicy().maxBackoff()).isEqualTo(Duration.ofSeconds(1));
    assertThat(resolved.retryPolicy().multiplier()).isEqualTo(1.5);
    assertThat(resolved.retryPolicy().jitterFactor()).isEqualTo(0.1);
    assertThat(resolved.retryPolicy().retryNonIdempotent()).isTrue();
    assertThat(resolved.circuitBreaker()).isNotNull();
    assertThat(resolved.circuitBreaker().failureThreshold()).isEqualTo(3);
    assertThat(resolved.circuitBreaker().openDuration()).isEqualTo(Duration.ofSeconds(15));
    assertThat(resolved.circuitBreaker().halfOpenMaxCalls()).isEqualTo(2);
    assertThat(resolved.bulkhead()).isNotNull();
    assertThat(resolved.bulkhead().maxConcurrent()).isEqualTo(12);
    assertThat(resolved.bulkhead().maxWait()).isEqualTo(Duration.ofMillis(200));

    HttpClientConfig empty = HttpClientConfig.fromConfig(Config.fromMap(Map.of()), "svc");
    assertThat(empty.retryPolicy()).isNull();
    assertThat(empty.circuitBreaker()).isNull();
    assertThat(empty.bulkhead()).isNull();
  }

  @Test
  void retriesNetworkErrorsAndRecordsBreakerOutcomesFor400And429() throws IOException {
    int deadPort;
    try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      deadPort = ss.getLocalPort();
    }
    CircuitBreaker breaker =
        CircuitBreaker.builder("net-cb")
            .failureThreshold(2)
            .openDuration(Duration.ofSeconds(30))
            .build();
    RetryPolicy retry =
        RetryPolicy.builder()
            .maxAttempts(2)
            .initialBackoff(Duration.ofMillis(2))
            .maxBackoff(Duration.ofMillis(5))
            .jitterFactor(0.0)
            .build();

    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + deadPort)
                .retryPolicy(retry)
                .circuitBreaker(breaker)
                .build())) {
      assertThatThrownBy(() -> client.get("/down").sendString())
          .isInstanceOf(HttpClientException.class);
      // 2 failed attempts tripped failureThreshold=2
      assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/bad",
        exchange -> {
          exchange.sendResponseHeaders(400, -1);
          exchange.close();
        });
    server.createContext(
        "/ok",
        exchange -> {
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.createContext(
        "/limit",
        exchange -> {
          exchange.sendResponseHeaders(429, -1);
          exchange.close();
        });
    server.start();

    CircuitBreaker statusCb =
        CircuitBreaker.builder("status-cb")
            .failureThreshold(2)
            .openDuration(Duration.ofSeconds(30))
            .build();
    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .circuitBreaker(statusCb)
                .build())) {
      // 429 counts as failure, 200 resets consecutive failures, 400 does not trip
      assertThat(client.get("/limit").exchange().status()).isEqualTo(429);
      assertThat(statusCb.metrics().consecutiveFailures()).isEqualTo(1);
      assertThat(client.get("/ok").exchange().status()).isEqualTo(200);
      assertThat(statusCb.metrics().consecutiveFailures()).isZero();
      assertThat(client.get("/bad").exchange().status()).isEqualTo(400);
      assertThat(statusCb.metrics().consecutiveFailures()).isZero();
    }
  }
}
