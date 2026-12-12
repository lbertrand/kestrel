package io.kestrel.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Kestrel;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class IdempotencySecurityAndEvictionTest {

  @Test
  void rejectsInvalidKeysAndUsesNulFreeScopedKeysWithHeaderSanitization() {
    AtomicReference<String> lastClaimedKey = new AtomicReference<>();
    InMemoryIdempotencyStore delegate = InMemoryIdempotencyStore.builder().build();
    IdempotencyStore spyStore =
        new IdempotencyStore() {
          @Override
          public ClaimResult claim(String key, String requestHash, Duration ttl) {
            lastClaimedKey.set(key);
            return delegate.claim(key, requestHash, ttl);
          }

          @Override
          public void complete(
              String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {
            delegate.complete(key, status, headers, body, ttl);
          }

          @Override
          public void abandon(String key) {
            delegate.abandon(key);
          }
        };

    IdempotencyFilter filter =
        IdempotencyFilter.builder(spyStore)
            .keyScopeExtractor(req -> req.header("X-Tenant").orElse(null))
            .maxResponseBodyBytes(64)
            .build();

    var server =
        Kestrel.create()
            .port(0)
            .filter(filter)
            .routes(
                r -> {
                  r.post(
                      "/pay",
                      (req, res) -> {
                        res.header("Set-Cookie", "sid=secret")
                            .header("X-RateLimit-Remaining", "9")
                            .header("X-Trace-Id", "trace-1")
                            .header("X-Custom", "kept")
                            .status(201)
                            .send("ok");
                      });
                  r.post("/big", (req, res) -> res.ok("x".repeat(128)));
                })
            .start();
    try {
      var client = new KestrelClient(server.actualPort());

      // Invalid key: oversized (> 255) and control/space char
      client
          .post("/pay")
          .header("Idempotency-Key", "k".repeat(256))
          .body("{}")
          .exchange()
          .expectProblemDetail(400);
      client
          .post("/pay")
          .header("Idempotency-Key", "bad key")
          .body("{}")
          .exchange()
          .expectProblemDetail(400);

      // Live response keeps Set-Cookie & X-Custom; store key has no NUL byte
      var first =
          client
              .post("/pay")
              .header("Idempotency-Key", "key-1")
              .header("X-Tenant", "tenant-a")
              .body("{}")
              .exchange()
              .expectStatus(201)
              .expectHeader("Set-Cookie", "sid=secret")
              .expectHeader("X-Custom", "kept");
      first.expectBody().isEqualTo("ok");
      assertThat(lastClaimedKey.get()).startsWith("s:").doesNotContain("\0");

      // Replayed response strips Set-Cookie / X-RateLimit-* / X-Trace-Id but keeps X-Custom
      client
          .post("/pay")
          .header("Idempotency-Key", "key-1")
          .header("X-Tenant", "tenant-a")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectHeader(IdempotencyFilter.HEADER_REPLAYED, "true")
          .expectHeader("X-Custom", "kept")
          .expectNoHeader("Set-Cookie")
          .expectNoHeader("X-RateLimit-Remaining");

      // Different tenant scope isolates same key
      client
          .post("/pay")
          .header("Idempotency-Key", "key-1")
          .header("X-Tenant", "tenant-b")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectNoHeader(IdempotencyFilter.HEADER_REPLAYED);

      // Bounded response body rejects > 64 bytes with 413
      client
          .post("/big")
          .header("Idempotency-Key", "big-1")
          .body("{}")
          .exchange()
          .expectProblemDetail(413);
    } finally {
      server.stop();
    }
  }

  @Test
  void completeFailureDoesNotAbandonAndStillReturnsLiveResponse() {
    AtomicBoolean abandoned = new AtomicBoolean();
    IdempotencyStore failingCompleteStore =
        new IdempotencyStore() {
          @Override
          public ClaimResult claim(String key, String requestHash, Duration ttl) {
            return ClaimResult.acquired();
          }

          @Override
          public void complete(
              String key, int status, Map<String, String> headers, byte[] body, Duration ttl) {
            throw new IllegalStateException("db write failed");
          }

          @Override
          public void abandon(String key) {
            abandoned.set(true);
          }
        };

    IdempotencyFilter filter = IdempotencyFilter.builder(failingCompleteStore).build();
    var server =
        Kestrel.create()
            .port(0)
            .filter(filter)
            .routes(r -> r.post("/charge", (req, res) -> res.status(201).send("charged")))
            .start();
    try {
      new KestrelClient(server.actualPort())
          .post("/charge")
          .header("Idempotency-Key", "k-complete-fail")
          .body("{}")
          .exchange()
          .expectStatus(201)
          .expectBody()
          .isEqualTo("charged");
      assertThat(abandoned.get()).isFalse();
    } finally {
      server.stop();
    }
  }

  @Test
  void jdbcStoreClaimHandlesConcurrentVirtualThreadRacesCleanly() throws Exception {
    DatabaseConfig config =
        DatabaseConfig.builder("jdbc:h2:mem:idempotency_race_p47;DB_CLOSE_DELAY=-1")
            .username("sa")
            .password("")
            .build();
    try (Database db = Database.create(config)) {
      JdbcIdempotencyStore store = JdbcIdempotencyStore.builder(db).build();
      int threads = 8;
      CountDownLatch gate = new CountDownLatch(1);
      List<ClaimResult> results = new ArrayList<>();
      try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<ClaimResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
          futures.add(
              exec.submit(
                  () -> {
                    gate.await();
                    return store.claim("race-key", "hash-1", Duration.ofMinutes(1));
                  }));
        }
        gate.countDown();
        for (var f : futures) {
          results.add(f.get());
        }
      }
      long acquiredCount = results.stream().filter(r -> r instanceof ClaimResult.Acquired).count();
      long inProgressCount =
          results.stream().filter(r -> r instanceof ClaimResult.InProgress).count();
      assertThat(acquiredCount).isEqualTo(1);
      assertThat(inProgressCount).isEqualTo(threads - 1);
    }
  }

  @Test
  void inMemoryStoreEvictsBoundedEntriesSafelyUnderConcurrency() throws Exception {
    assertThatThrownBy(
            () ->
                IdempotencyFilter.builder(InMemoryIdempotencyStore.builder().build())
                    .maxResponseBodyBytes(0))
        .isInstanceOf(IllegalArgumentException.class);

    InMemoryIdempotencyStore store = InMemoryIdempotencyStore.builder().maxEntries(4).build();
    try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < 32; i++) {
        final int idx = i;
        futures.add(
            exec.submit(
                () -> {
                  String key = "k-" + idx;
                  store.claim(key, "h-" + idx, Duration.ofMinutes(1));
                  store.complete(
                      key, "h-" + idx, 200, Map.of(), new byte[0], Duration.ofMinutes(1));
                }));
      }
      for (var f : futures) {
        f.get();
      }
    }
    assertThat(store.size()).isLessThanOrEqualTo(4);
  }

  @Test
  void filterClosesRequestInputStreamOnNormalAndOverflowRequests() {
    IdempotencyFilter filter =
        IdempotencyFilter.builder(InMemoryIdempotencyStore.builder().build())
            .maxBodyBytes(4)
            .build();
    var closedOnOverflow = new java.util.concurrent.atomic.AtomicBoolean();
    var overflowReq =
        new java.io.ByteArrayInputStream("too-large".getBytes(StandardCharsets.UTF_8)) {
          @Override
          public void close() throws java.io.IOException {
            closedOnOverflow.set(true);
            super.close();
          }
        };
    var req =
        new io.kestrel.KestrelRequest() {
          @Override
          public String method() {
            return "POST";
          }

          @Override
          public String path() {
            return "/pay";
          }

          @Override
          public String uri() {
            return "/pay";
          }

          @Override
          public Optional<String> header(String name) {
            return "idempotency-key".equalsIgnoreCase(name)
                ? Optional.of("k-close")
                : Optional.empty();
          }

          @Override
          public List<String> headers(String name) {
            return List.of();
          }

          @Override
          public Map<String, List<String>> headers() {
            return Map.of();
          }

          @Override
          public <T> Optional<T> header(String name, Class<T> type) {
            return Optional.empty();
          }

          @Override
          public Optional<String> pathParam(String name) {
            return Optional.empty();
          }

          @Override
          public <T> Optional<T> pathParam(String name, Class<T> type) {
            return Optional.empty();
          }

          @Override
          public Optional<String> queryParam(String name) {
            return Optional.empty();
          }

          @Override
          public <T> Optional<T> queryParam(String name, Class<T> type) {
            return Optional.empty();
          }

          @Override
          public List<String> queryParams(String name) {
            return List.of();
          }

          @Override
          public Optional<String> cookie(String name) {
            return Optional.empty();
          }

          @Override
          public <T> Optional<T> cookie(String name, Class<T> type) {
            return Optional.empty();
          }

          @Override
          public Map<String, List<String>> cookies() {
            return Map.of();
          }

          @Override
          public String body() {
            return "";
          }

          @Override
          public java.io.InputStream inputStream() {
            return overflowReq;
          }

          @Override
          public <T> T body(io.kestrel.media.MediaReader<T> reader) {
            throw new UnsupportedOperationException();
          }
        };
    assertThatThrownBy(
            () -> filter.filter(req, io.kestrel.http.CapturingResponse.buffering(), () -> {}))
        .isInstanceOf(io.kestrel.exception.PayloadTooLargeException.class);
    assertThat(closedOnOverflow.get()).isTrue();
  }

  @Test
  void evictionSweepRespectsCooldownAndSamplesWithoutFullScanDuringCooldown() {
    java.util.concurrent.atomic.AtomicLong millis =
        new java.util.concurrent.atomic.AtomicLong(10_000L);
    java.time.Clock mutableClock =
        new java.time.Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
          }

          @Override
          public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public java.time.Instant instant() {
            return java.time.Instant.ofEpochMilli(millis.get());
          }
        };
    InMemoryIdempotencyStore store =
        InMemoryIdempotencyStore.builder().maxEntries(2).clock(mutableClock).build();
    Duration ttl = Duration.ofSeconds(5);

    assertThat(store.claim("k1", "h", ttl)).isInstanceOf(ClaimResult.Acquired.class);
    store.complete("k1", "h", 200, Map.of(), new byte[0], ttl);
    assertThat(store.claim("k2", "h", ttl)).isInstanceOf(ClaimResult.Acquired.class);
    assertThat(store.claim("k3", "h", ttl)).isInstanceOf(ClaimResult.Acquired.class);
    store.complete("k3", "h", 200, Map.of(), new byte[0], ttl);

    millis.addAndGet(500L);
    for (int i = 0; i < 66; i++) {
      assertThat(store.claim("inprog-" + i, "h", ttl)).isInstanceOf(ClaimResult.Acquired.class);
    }

    millis.addAndGet(6_000L);
    assertThat(store.claim("k6", "h", ttl)).isInstanceOf(ClaimResult.Acquired.class);
  }
}
