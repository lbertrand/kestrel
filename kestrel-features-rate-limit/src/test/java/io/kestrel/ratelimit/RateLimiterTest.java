package io.kestrel.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class RateLimiterTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis;

    MutableClock(long initialMillis) {
      this.millis = new AtomicLong(initialMillis);
    }

    void advance(Duration duration) {
      millis.addAndGet(duration.toMillis());
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis.get());
    }

    @Override
    public long millis() {
      return millis.get();
    }
  }

  @Test
  void tokenBucketConsumesBurstRefillsDeterministicallyAndCapsAtBurst() {
    MutableClock clock = new MutableClock(1_000L);
    RateLimiter limiter =
        RateLimiter.builder()
            .permits(2)
            .period(Duration.ofSeconds(10))
            .burst(3)
            .clock(clock)
            .build();

    assertThat(limiter.permits()).isEqualTo(2);
    assertThat(limiter.burst()).isEqualTo(3);
    assertThat(limiter.period()).isEqualTo(Duration.ofSeconds(10));
    assertThat(limiter.maxTrackedKeys()).isEqualTo(10_000);

    RateLimitDecision d1 = limiter.tryAcquire("client-a");
    RateLimitDecision d2 = limiter.tryAcquire("client-a");
    RateLimitDecision d3 = limiter.tryAcquire("client-a");
    RateLimitDecision d4 = limiter.tryAcquire("client-a");

    assertThat(d1).isEqualTo(RateLimitDecision.allowed(2, 3));
    assertThat(d2).isEqualTo(RateLimitDecision.allowed(1, 3));
    assertThat(d3).isEqualTo(RateLimitDecision.allowed(0, 3));
    assertThat(d4.allowed()).isFalse();
    assertThat(d4.remaining()).isZero();
    assertThat(d4.limit()).isEqualTo(3);
    assertThat(d4.retryAfter()).isEqualTo(Duration.ofSeconds(5));

    // Advance 5s -> 1 permit refills (2 permits per 10s = 0.2 permits/sec).
    clock.advance(Duration.ofSeconds(5));
    RateLimitDecision d5 = limiter.tryAcquire("client-a");
    assertThat(d5.allowed()).isTrue();
    assertThat(d5.remaining()).isZero();

    // Advance 2.5s -> partial refill (0.5 permits), still rejected with 2.5s retryAfter.
    clock.advance(Duration.ofMillis(2_500));
    RateLimitDecision dPartial = limiter.tryAcquire("client-a");
    assertThat(dPartial.allowed()).isFalse();
    assertThat(dPartial.retryAfter()).isEqualTo(Duration.ofMillis(2_500));

    // Advance 60s -> caps at burst = 3 (remaining = 2 after 1 acquire).
    clock.advance(Duration.ofSeconds(60));
    RateLimitDecision d6 = limiter.tryAcquire("client-a");
    assertThat(d6).isEqualTo(RateLimitDecision.allowed(2, 3));
  }

  @Test
  void boundedKeyStoreEvictsStaleAndOldestKeys() {
    MutableClock clock = new MutableClock(1_000L);
    RateLimiter limiter =
        RateLimiter.builder()
            .permits(5)
            .period(Duration.ofSeconds(10))
            .maxTrackedKeys(3)
            .clock(clock)
            .build();

    limiter.tryAcquire("k1");
    clock.advance(Duration.ofSeconds(1));
    limiter.tryAcquire("k2");
    clock.advance(Duration.ofSeconds(1));
    limiter.tryAcquire("k3");
    assertThat(limiter.trackedKeyCount()).isEqualTo(3);

    // Active eviction (not stale yet): oldest k1 is evicted before inserting k4.
    limiter.tryAcquire("k4");
    assertThat(limiter.trackedKeyCount()).isEqualTo(3);

    // Stale eviction at exact period boundary: advance so k2/k3/k4 are stale, k1 is evicted
    // cleanly.
    clock.advance(Duration.ofSeconds(10));
    limiter.tryAcquire("k5");
    assertThat(limiter.trackedKeyCount()).isEqualTo(1);
  }

  @Test
  void concurrentVirtualThreadAcquireEnforcesExactBurstLimit() throws Exception {
    MutableClock clock = new MutableClock(1_000L);
    RateLimiter limiter =
        RateLimiter.builder().permits(10).period(Duration.ofMinutes(1)).clock(clock).build();

    int callers = 32;
    CountDownLatch startGate = new CountDownLatch(1);
    AtomicInteger allowed = new AtomicInteger();
    AtomicInteger rejected = new AtomicInteger();

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < callers; i++) {
        futures.add(
            executor.submit(
                () -> {
                  startGate.await(5, TimeUnit.SECONDS);
                  if (limiter.tryAcquire("shared").allowed()) {
                    allowed.incrementAndGet();
                  } else {
                    rejected.incrementAndGet();
                  }
                  return null;
                }));
      }
      startGate.countDown();
      for (Future<?> f : futures) {
        f.get(5, TimeUnit.SECONDS);
      }
    }

    assertThat(allowed.get()).isEqualTo(10);
    assertThat(rejected.get()).isEqualTo(22);
  }

  @Test
  @SuppressWarnings("NullAway")
  void validationGuardsRejectInvalidBuilderAndDecisionArguments() {
    assertThat(
            RateLimiter.builder()
                .permits(1)
                .burst(1)
                .maxTrackedKeys(1)
                .period(Duration.ofMillis(1))
                .build()
                .burst())
        .isEqualTo(1);
    assertThatThrownBy(() -> RateLimiter.builder().build())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("permits");
    assertThatThrownBy(() -> RateLimiter.builder().permits(1).build())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("period");
    assertThatThrownBy(() -> RateLimiter.builder().permits(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().burst(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().maxTrackedKeys(0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().period(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().period(Duration.ofNanos(100)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().key(RateLimitKey.HEADER))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().keyHeader(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().keyHeader(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RateLimiter.builder().keyExtractor(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> RateLimiter.builder().clock(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> RateLimiter.filter(null)).isInstanceOf(NullPointerException.class);

    assertThatThrownBy(() -> new RateLimitDecision(true, -1, 1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RateLimitDecision(true, 0, 0, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RateLimitDecision(true, 0, 1, Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    var decision = RateLimitDecision.rejected(1, Duration.ofSeconds(1));
    assertThat(new RateLimitExceededException("boom", decision).decision()).isEqualTo(decision);
  }

  @Test
  void enforceOrThrowSetsHeadersAndThrowsWhenRejected() {
    MutableClock clock = new MutableClock(1_000L);
    RateLimiter limiter =
        RateLimiter.builder().permits(1).period(Duration.ofSeconds(10)).clock(clock).build();
    var server =
        io.kestrel.Kestrel.create()
            .port(0)
            .exceptionMapper(RateLimiter.exceptionMapper())
            .routes(
                r ->
                    r.get(
                        "/limited",
                        (req, res) -> {
                          limiter.enforceOrThrow(req, res);
                          res.ok("allowed");
                        }))
            .build();
    server.start();
    try {
      var client = new io.kestrel.testing.KestrelClient(server.actualPort());
      client
          .get("/limited")
          .exchange()
          .expectStatus(200)
          .expectHeader(RateLimiter.HEADER_LIMIT, "1")
          .expectHeader(RateLimiter.HEADER_REMAINING, "0")
          .expectBody()
          .isEqualTo("allowed");

      client
          .get("/limited")
          .exchange()
          .expectStatus(429)
          .expectHeader(io.kestrel.http.HttpHeaderNames.RETRY_AFTER, "10")
          .expectProblemDetail(429);
    } finally {
      server.stop();
    }
  }
}
