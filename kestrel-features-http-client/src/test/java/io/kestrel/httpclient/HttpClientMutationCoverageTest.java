package io.kestrel.httpclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.Config;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HttpClientMutationCoverageTest {

  @Test
  void circuitBreakerTransitionsHalfOpenClosedAndResetsCleanly() {
    AtomicLong millis = new AtomicLong(1_000L);
    Clock clock =
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
          }
        };
    CircuitBreaker cb =
        CircuitBreaker.builder("cb")
            .failureThreshold(2)
            .openDuration(Duration.ofSeconds(10))
            .halfOpenMaxCalls(2)
            .clock(clock)
            .build();

    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    cb.recordFailure(cb.beforeCall());
    assertThat(cb.metrics().consecutiveFailures()).isEqualTo(1);
    cb.recordSuccess();
    assertThat(cb.metrics().consecutiveFailures()).isZero();

    cb.recordFailure(cb.beforeCall());
    cb.recordFailure(cb.beforeCall());
    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.OPEN);
    assertThatThrownBy(cb::beforeCall).isInstanceOf(CircuitOpenException.class);

    millis.addAndGet(10_000L);
    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    long p1 = cb.beforeCall();
    cb.releaseHalfOpenPermit(p1);
    long p2 = cb.beforeCall();
    long p3 = cb.beforeCall();
    assertThatThrownBy(cb::beforeCall).isInstanceOf(CircuitOpenException.class);
    cb.recordSuccess();
    cb.recordSuccess();
    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    assertThat(p1).isPositive();
    assertThat(p2).isPositive();
    assertThat(p3).isPositive();

    cb.recordFailure(cb.beforeCall());
    cb.reset();
    assertThat(cb.metrics().consecutiveFailures()).isZero();
  }

  @Test
  void configLoaderAndResponseStatusBoundsWorkAcrossAllKeys() {
    HttpClientConfig cfg =
        HttpClientConfig.fromConfig(
            Config.fromMap(
                Map.of(
                    "kestrel.http-client.base-url",
                    "http://localhost:8080/",
                    "kestrel.http-client.connect-timeout",
                    "PT2S",
                    "kestrel.http-client.request-timeout",
                    "PT5S",
                    "kestrel.http-client.follow-redirects",
                    "false",
                    "kestrel.http-client.max-redirects",
                    "3",
                    "kestrel.http-client.circuit-breaker.failure-threshold",
                    "4",
                    "kestrel.http-client.bulkhead.max-concurrency",
                    "8")),
            "kestrel.http-client");
    assertThat(cfg.baseUrl()).isEqualTo("http://localhost:8080");
    assertThat(cfg.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(cfg.requestTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(cfg.followRedirects()).isFalse();
    assertThat(cfg.maxRedirects()).isEqualTo(3);

    KestrelHttpClient client = KestrelHttpClient.create(cfg);
    assertThatThrownBy(() -> client.get("/{id}").pathParam("id", ".."))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> client.get("/{id}").timeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    client.stop(Duration.ofSeconds(1));
    client.stop(Duration.ofSeconds(1));

    assertThat(new HttpClientResponse<>(199, Map.of(), "", null).isSuccessful()).isFalse();
    assertThat(new HttpClientResponse<>(200, Map.of(), "", null).isSuccessful()).isTrue();
    assertThat(new HttpClientResponse<>(299, Map.of(), "", null).isSuccessful()).isTrue();
    assertThat(new HttpClientResponse<>(300, Map.of(), "", null).isSuccessful()).isFalse();
  }

  @Test
  void redirectsRetriesAndBodyContentTypesWork() throws Exception {
    var attempts = new java.util.concurrent.atomic.AtomicInteger();
    HttpServer server =
        HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/r301",
        ex -> {
          ex.getResponseHeaders().add("Location", "/target");
          ex.sendResponseHeaders(301, -1);
          ex.close();
        });
    server.createContext(
        "/r307",
        ex -> {
          ex.getResponseHeaders().add("Location", "/echo");
          ex.sendResponseHeaders(307, -1);
          ex.close();
        });
    server.createContext(
        "/rfile",
        ex -> {
          ex.getResponseHeaders().add("Location", "file:///a");
          ex.sendResponseHeaders(302, -1);
          ex.close();
        });
    server.createContext(
        "/rloop",
        ex -> {
          ex.getResponseHeaders().add("Location", "/rloop");
          ex.sendResponseHeaders(302, -1);
          ex.close();
        });
    server.createContext(
        "/target",
        ex -> {
          byte[] b =
              ("get:" + ex.getRequestMethod()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          try (var os = ex.getResponseBody()) {
            os.write(b);
          }
        });
    server.createContext(
        "/echo",
        ex -> {
          String ct = ex.getRequestHeaders().getFirst("Content-Type");
          String body =
              new String(
                  ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
          byte[] b = (ct + ":" + body).getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          try (var os = ex.getResponseBody()) {
            os.write(b);
          }
        });
    server.createContext(
        "/retry",
        ex -> {
          if (attempts.incrementAndGet() == 1) {
            ex.getResponseHeaders().add("Retry-After", "0");
            ex.sendResponseHeaders(503, -1);
            ex.close();
          } else {
            byte[] b = "ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (var os = ex.getResponseBody()) {
              os.write(b);
            }
          }
        });
    server.start();
    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .followRedirects(true)
                .maxRedirects(1)
                .retryPolicy(
                    RetryPolicy.builder()
                        .maxAttempts(2)
                        .initialBackoff(Duration.ofMillis(1))
                        .maxBackoff(Duration.ofMillis(5))
                        .build())
                .build())) {
      assertThat(client.post("/r301").body("x").sendString()).isEqualTo("get:GET");
      assertThat(client.post("/r307").contentType("application/custom").body("hi").sendString())
          .isEqualTo("application/custom:hi");
      assertThat(client.get("/retry").sendString()).isEqualTo("ok");
      assertThatThrownBy(() -> client.get("/rfile").sendString())
          .isInstanceOf(HttpClientException.class);
      assertThatThrownBy(() -> client.get("/rloop").sendString())
          .isInstanceOf(HttpClientException.class);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void retryPolicyBoundsCircuitBreakerStaleGenerationsAndDisabledConfigWork() {
    assertThatThrownBy(() -> RetryPolicy.builder().maxAttempts(0))
        .isInstanceOf(IllegalArgumentException.class);
    RetryPolicy policy =
        RetryPolicy.builder()
            .maxAttempts(1)
            .initialBackoff(Duration.ofMillis(10))
            .maxBackoff(Duration.ofMillis(50))
            .multiplier(2.0)
            .jitterFactor(0.5)
            .build();
    assertThat(RetryPolicy.parseRetryAfter(java.util.Optional.of("0"))).isEqualTo(Duration.ZERO);
    assertThat(RetryPolicy.parseRetryAfter(java.util.Optional.of("-1"))).isNull();
    assertThat(policy.computeDelay(1, null, () -> 0.0))
        .isNotEqualTo(policy.computeDelay(1, null, () -> 1.0));
    assertThat(policy.computeDelay(20, null, () -> 0.5)).isLessThanOrEqualTo(Duration.ofMillis(50));
    assertThat(policy.computeDelay(1, Duration.ofMillis(30), () -> 0.5))
        .isGreaterThanOrEqualTo(Duration.ofMillis(30));
    assertThat(policy.computeDelay(1, Duration.ofSeconds(2), () -> 0.5))
        .isEqualTo(Duration.ofMillis(50));

    HttpClientConfig disabledCfg =
        HttpClientConfig.fromConfig(
            Config.fromMap(
                Map.of(
                    "kestrel.http-client.circuit-breaker.enabled",
                    "false",
                    "kestrel.http-client.bulkhead.enabled",
                    "false")),
            "kestrel.http-client");
    assertThat(disabledCfg.circuitBreaker()).isNull();
    assertThat(disabledCfg.bulkhead()).isNull();

    KestrelHttpClient c = KestrelHttpClient.create(disabledCfg);
    assertThatThrownBy(() -> c.get("/{id}").pathParam("id", "a/b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> c.get("/{id}").pathParam("id", "a\\b"))
        .isInstanceOf(IllegalArgumentException.class);
    io.kestrel.media.MediaWriter<String> blankWriter =
        new io.kestrel.media.MediaWriter<>() {
          @Override
          public String contentType() {
            return "";
          }

          @Override
          public void write(String value, java.io.OutputStream os) {
            try {
              os.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
              throw new java.io.UncheckedIOException(e);
            }
          }
        };
    assertThat(c.post("/x").contentType("application/custom").body("v", blankWriter)).isNotNull();
    c.close();

    var ex =
        new HttpClientException(
            404, "missing", io.kestrel.ProblemDetail.of(404, "Not Found", "missing"));
    assertThat(ex.getMessage()).contains("404").contains("Not Found");

    // CircuitBreaker stale generation checks
    var millis2 = new AtomicLong(1_000L);
    Clock clock2 =
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return Instant.ofEpochMilli(millis2.get());
          }
        };
    var cb =
        CircuitBreaker.builder("cb2")
            .failureThreshold(1)
            .openDuration(Duration.ofMillis(10))
            .halfOpenMaxCalls(2)
            .clock(clock2)
            .build();
    long g0 = cb.beforeCall();
    cb.recordFailure(g0);
    millis2.addAndGet(10L);
    long g1 = cb.beforeCall();
    assertThat(g1).isGreaterThan(g0);
    cb.recordSuccess(g0);
    cb.releaseHalfOpenPermit(g0);
    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    cb.recordSuccess(g1);
    long g2 = cb.beforeCall();
    cb.recordSuccess(g2);
    assertThat(cb.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    cb.reset();
    assertThat(cb.beforeCall()).isGreaterThan(g1);
  }

  @Test
  void enforcesBodyLimitAndRedirect308PreservesPostMethod() throws Exception {
    var server =
        com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/r308",
        ex -> {
          ex.getResponseHeaders().add("Location", "/method");
          ex.sendResponseHeaders(308, -1);
          ex.close();
        });
    server.createContext(
        "/method",
        ex -> {
          byte[] b = ex.getRequestMethod().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          try (var os = ex.getResponseBody()) {
            os.write(b);
          }
        });
    server.createContext(
        "/body",
        ex -> {
          String payload = ex.getRequestURI().getQuery();
          byte[] b = payload.getBytes(java.nio.charset.StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          try (var os = ex.getResponseBody()) {
            os.write(b);
          }
        });
    server.start();
    try (KestrelHttpClient client =
        KestrelHttpClient.create(
            HttpClientConfig.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .followRedirects(true)
                .maxResponseBodyBytes(5)
                .build())) {
      assertThat(client.post("/r308").body("x").sendString()).isEqualTo("POST");
      assertThat(client.get("/body?12345").sendString()).isEqualTo("12345");
      assertThatThrownBy(() -> client.get("/body?123456").sendString())
          .isInstanceOf(HttpClientException.class);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void distinguishesStatus499From500AndWaitsOnRetryBackoff() throws Exception {
    var attempts = new java.util.concurrent.atomic.AtomicInteger();
    var server =
        com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/status",
        ex -> {
          int code = Integer.parseInt(ex.getRequestURI().getQuery());
          ex.sendResponseHeaders(code, -1);
          ex.close();
        });
    server.createContext(
        "/slow-retry",
        ex -> {
          if (attempts.incrementAndGet() == 1) {
            ex.sendResponseHeaders(503, -1);
            ex.close();
          } else {
            byte[] b = "ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (var os = ex.getResponseBody()) {
              os.write(b);
            }
          }
        });
    server.start();
    var cb =
        CircuitBreaker.builder("status-cb")
            .failureThreshold(1)
            .openDuration(Duration.ofSeconds(10))
            .build();
    try (KestrelHttpClient retryClient =
            KestrelHttpClient.create(
                HttpClientConfig.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .retryPolicy(
                        RetryPolicy.builder()
                            .maxAttempts(2)
                            .initialBackoff(Duration.ofMillis(40))
                            .maxBackoff(Duration.ofMillis(100))
                            .jitterFactor(0.0)
                            .build())
                    .build());
        KestrelHttpClient cbClient =
            KestrelHttpClient.create(
                HttpClientConfig.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .circuitBreaker(cb)
                    .build())) {
      long t0 = System.nanoTime();
      assertThat(retryClient.get("/slow-retry").sendString()).isEqualTo("ok");
      assertThat(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0))
          .isGreaterThanOrEqualTo(30L);
      assertThat(cbClient.get("/status?499").exchange().status()).isEqualTo(499);
      assertThat(cb.state()).isEqualTo(CircuitBreaker.State.CLOSED);
      assertThat(cbClient.get("/status?500").exchange().status()).isEqualTo(500);
      assertThat(cb.state()).isEqualTo(CircuitBreaker.State.OPEN);
    } finally {
      server.stop(0);
    }
  }
}
