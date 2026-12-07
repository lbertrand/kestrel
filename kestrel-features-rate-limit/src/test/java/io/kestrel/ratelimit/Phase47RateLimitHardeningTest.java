package io.kestrel.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import io.kestrel.Kestrel;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class Phase47RateLimitHardeningTest {

  @Test
  void trustedProxyHopsReadsRightToLeftAndRejectsNegativeHops() {
    assertThatThrownBy(() -> RateLimiter.builder().trustedProxyHops(-1))
        .isInstanceOf(IllegalArgumentException.class);

    Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    RateLimiter oneHop =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.IP)
            .trustedProxyHops(1)
            .clock(clock)
            .build();
    RateLimiter twoHops =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .key(RateLimitKey.IP)
            .trustedProxyHops(2)
            .clock(clock)
            .build();

    var server =
        Kestrel.create()
            .port(0)
            .filter("/one", oneHop.asFilter())
            .filter("/two", twoHops.asFilter())
            .routes(
                r -> {
                  r.get("/one", (req, res) -> res.ok("ok"));
                  r.get("/two", (req, res) -> res.ok("ok"));
                })
            .start();
    try {
      var client = new KestrelClient(server.actualPort());
      // Spoofing leftmost IP must NOT bypass the rightmost proxy entry (198.51.100.20)
      client
          .get("/one")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "1.1.1.1, 198.51.100.20")
          .exchange()
          .expectStatus(200);
      client
          .get("/one")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "2.2.2.2, 198.51.100.20")
          .exchange()
          .expectStatus(429);

      // 2 hops selects 198.51.100.30 from "9.9.9.9, 198.51.100.30, 10.0.0.2"
      client
          .get("/two")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "9.9.9.9, 198.51.100.30, 10.0.0.2")
          .exchange()
          .expectStatus(200);
      client
          .get("/two")
          .header(HttpHeaderNames.X_FORWARDED_FOR, "8.8.8.8, 198.51.100.30, 10.0.0.5")
          .exchange()
          .expectStatus(429);
    } finally {
      server.stop();
    }
  }

  @Test
  void activeThrottledBucketIsNeverEvictedUnderKeyFloodAndSharesOverflowBucket() {
    Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    RateLimiter limiter =
        RateLimiter.builder()
            .permits(1)
            .period(Duration.ofSeconds(10))
            .maxTrackedKeys(2)
            .clock(clock)
            .build();

    assertThat(limiter.tryAcquire("attacker").allowed()).isTrue();
    assertThat(limiter.tryAcquire("attacker").allowed()).isFalse();
    assertThat(limiter.tryAcquire("victim").allowed()).isTrue();
    assertThat(limiter.trackedKeyCount()).isEqualTo(2);

    // Flood with many new keys while attacker & victim are still active (not stale)
    for (int i = 0; i < 20; i++) {
      limiter.tryAcquire("flood-" + i);
    }
    assertThat(limiter.trackedKeyCount()).isEqualTo(2);
    // Overflow bucket only has 1 permit, so subsequent flood keys are throttled
    assertThat(limiter.tryAcquire("flood-after").allowed()).isFalse();
    // Active throttled attacker bucket must NOT have been evicted
    assertThat(limiter.tryAcquire("attacker").allowed()).isFalse();
  }

  @Test
  void oversizedKeysAreHashedDeterministically() {
    Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    RateLimiter limiter =
        RateLimiter.builder().permits(1).period(Duration.ofSeconds(10)).clock(clock).build();

    String longKey = "x".repeat(500);
    assertThat(limiter.tryAcquire(longKey).allowed()).isTrue();
    assertThat(limiter.tryAcquire(longKey).allowed()).isFalse();
    assertThat(limiter.trackedKeyCount()).isEqualTo(1);
  }
}
