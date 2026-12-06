package io.kestrel.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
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

class CacheTest {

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
  void basicPutGetInvalidateAndLifecycleStats() {
    MutableClock clock = new MutableClock(1_000L);
    try (Cache<String, String> cache =
        Cache.<String, String>builder(" users ")
            .maxSize(10)
            .ttl(Duration.ofSeconds(30))
            .clock(clock)
            .build()) {
      cache.start();
      assertThat(cache.name()).isEqualTo("users");
      assertThat(cache.maxSize()).isEqualTo(10);
      assertThat(cache.ttl()).isEqualTo(Duration.ofSeconds(30));
      assertThat(cache.isClosed()).isFalse();
      assertThat(cache.stats().hitRate()).isZero();

      assertThat(cache.getIfPresent("missing")).isEmpty();
      cache.put("a", "alpha");
      assertThat(cache.size()).isEqualTo(1);
      assertThat(cache.getIfPresent("a")).contains("alpha");
      assertThat(cache.get("a", () -> "should-not-run")).isEqualTo("alpha");

      cache.invalidate("a");
      assertThat(cache.getIfPresent("a")).isEmpty();

      cache.put("b", "beta");
      cache.invalidateAll();
      assertThat(cache.size()).isZero();
      cache.put("c", "gamma");
      cache.put("d", "delta");
      assertThat(cache.stats().evictions()).isZero();

      CacheStats stats = cache.stats();
      assertThat(stats.hits()).isEqualTo(2);
      assertThat(stats.misses()).isEqualTo(2);
      assertThat(stats.hitRate()).isEqualTo(0.5d);

      cache.stop(Duration.ofSeconds(1));
      cache.stop(Duration.ofSeconds(1));
      assertThat(cache.isClosed()).isTrue();
      assertThat(cache.size()).isZero();
      assertThat(cache.getIfPresent("c")).isEmpty();
    }
  }

  @Test
  void ttlExpirationIsDeterministicWithClock() {
    MutableClock clock = new MutableClock(10_000L);
    try (Cache<String, Integer> cache =
        Cache.<String, Integer>builder("ttl").ttl(Duration.ofMillis(500)).clock(clock).build()) {
      assertThat(cache.get("k", () -> 1)).isEqualTo(1);

      clock.advance(Duration.ofMillis(499));
      assertThat(cache.getIfPresent("k")).contains(1);

      clock.advance(Duration.ofMillis(1));
      assertThat(cache.getIfPresent("k")).isEmpty();
      assertThat(cache.size()).isZero();
      assertThat(cache.get("k", () -> 2)).isEqualTo(2);
    }
  }

  @Test
  void lruEvictionHonorsMaxSizeAndReadRecency() {
    MutableClock clock = new MutableClock(1_000L);
    try (Cache<String, String> cache =
        Cache.<String, String>builder("lru")
            .maxSize(2)
            .ttl(Duration.ofMinutes(5))
            .clock(clock)
            .build()) {
      cache.put("k1", "v1");
      cache.put("k2", "v2");

      // Touch k1 via get(key, loader) hit so k2 becomes the least recently used entry.
      assertThat(cache.get("k1", () -> "unused")).isEqualTo("v1");

      cache.put("k3", "v3");
      assertThat(cache.size()).isEqualTo(2);
      assertThat(cache.getIfPresent("k1")).contains("v1");
      assertThat(cache.getIfPresent("k3")).contains("v3");
      assertThat(cache.getIfPresent("k2")).isEmpty();
      assertThat(cache.stats().evictions()).isEqualTo(1);
    }
  }

  @Test
  void singleflightCoalescesConcurrentVirtualThreadMisses() throws Exception {
    MutableClock clock = new MutableClock(1_000L);
    try (Cache<String, String> cache =
            Cache.<String, String>builder("sf")
                .maxSize(100)
                .ttl(Duration.ofMinutes(1))
                .clock(clock)
                .build();
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      int callers = 16;
      AtomicInteger loaderCalls = new AtomicInteger();
      CountDownLatch loaderEntered = new CountDownLatch(1);
      CountDownLatch releaseLoader = new CountDownLatch(1);
      CountDownLatch allReady = new CountDownLatch(callers);

      List<Future<String>> futures = new ArrayList<>();
      for (int i = 0; i < callers; i++) {
        futures.add(
            executor.submit(
                () -> {
                  allReady.countDown();
                  allReady.await(5, TimeUnit.SECONDS);
                  return cache.get(
                      "hot",
                      () -> {
                        loaderCalls.incrementAndGet();
                        loaderEntered.countDown();
                        releaseLoader.await(5, TimeUnit.SECONDS);
                        return "computed";
                      });
                }));
      }

      assertThat(loaderEntered.await(5, TimeUnit.SECONDS)).isTrue();
      // Give sibling virtual threads a moment to join inFlight before releasing loader.
      Thread.sleep(50);
      releaseLoader.countDown();

      for (Future<String> future : futures) {
        assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo("computed");
      }

      assertThat(loaderCalls.get()).isEqualTo(1);
      assertThat(cache.stats().misses()).isEqualTo(callers);
      assertThat(cache.stats().coalescedMisses()).isGreaterThanOrEqualTo(1);
    }
  }

  @Test
  void singleflightFailureClearsInFlightAndWrapsCheckedExceptions() throws Exception {
    try (Cache<String, String> cache = Cache.<String, String>builder("failures").build()) {
      assertThatThrownBy(
              () ->
                  cache.get(
                      "checked",
                      () -> {
                        throw new IOException("io boom");
                      }))
          .isInstanceOf(CacheLoadException.class)
          .hasCauseInstanceOf(IOException.class);

      assertThatThrownBy(
              () ->
                  cache.get(
                      "unchecked",
                      () -> {
                        throw new IllegalArgumentException("bad arg");
                      }))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("bad arg");

      assertThatThrownBy(() -> cache.get("null-val", () -> null))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("returned null");

      assertThat(cache.stats().loadFailures()).isEqualTo(3);

      // In-flight entries were cleared, so subsequent loads succeed.
      assertThat(cache.get("checked", () -> "recovered")).isEqualTo("recovered");
    }
  }

  @Test
  @SuppressWarnings("NullAway")
  void validationGuardsRejectInvalidBuilderAndStatsArguments() {
    assertThatThrownBy(() -> Cache.builder(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
    assertThatThrownBy(() -> Cache.builder(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
    assertThat(Cache.builder("one").maxSize(1).build().maxSize()).isEqualTo(1);
    assertThat(new CacheStats("ok", 0, 1, 0, 0, 0, 0, 0).maxSize()).isEqualTo(1);
    assertThatThrownBy(() -> Cache.builder("x").maxSize(0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxSize");
    assertThatThrownBy(() -> Cache.builder("x").ttl(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Cache.builder("x").ttl(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ttl");
    assertThatThrownBy(() -> Cache.builder("x").ttl(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ttl");
    assertThatThrownBy(() -> Cache.builder("x").clock(null))
        .isInstanceOf(NullPointerException.class);

    assertThatThrownBy(() -> new CacheStats(null, 0, 1, 0, 0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats(" ", 0, 1, 0, 0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", -1, 1, 0, 0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 0, 0, 0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 1, -1, 0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 1, 0, -1, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 1, 0, 0, -1, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 1, 0, 0, 0, -1, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CacheStats("ok", 0, 1, 0, 0, 0, 0, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void singleflightPropagatesLoaderFailureToCoalescedWaiters() throws Exception {
    try (Cache<String, String> cache = Cache.<String, String>builder("sf-fail").build();
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);

      Future<String> first =
          executor.submit(
              () ->
                  cache.get(
                      "k",
                      () -> {
                        entered.countDown();
                        release.await(5, TimeUnit.SECONDS);
                        throw new IOException("shared failure");
                      }));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      Future<String> second = executor.submit(() -> cache.get("k", () -> "unused"));
      Thread.sleep(30);
      release.countDown();

      assertThatThrownBy(first::get).hasCauseInstanceOf(CacheLoadException.class);
      assertThatThrownBy(second::get).hasCauseInstanceOf(CacheLoadException.class);
    }
  }

  @Test
  void invalidateAndInvalidateAllFenceInFlightLoadsAndExpiredPurgeDoesNotCountAsEviction()
      throws Exception {
    MutableClock clock = new MutableClock(1_000L);
    try (Cache<String, String> cache =
            Cache.<String, String>builder("fencing")
                .maxSize(2)
                .ttl(Duration.ofSeconds(10))
                .clock(clock)
                .build();
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      Future<String> load =
          executor.submit(
              () ->
                  cache.get(
                      "k1",
                      () -> {
                        entered.countDown();
                        release.await(5, TimeUnit.SECONDS);
                        return "stale-v1";
                      }));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      cache.invalidate("k1");
      release.countDown();
      assertThat(load.get()).isEqualTo("stale-v1");
      assertThat(cache.getIfPresent("k1")).isEmpty();

      CountDownLatch entered2 = new CountDownLatch(1);
      CountDownLatch release2 = new CountDownLatch(1);
      Future<String> load2 =
          executor.submit(
              () ->
                  cache.get(
                      "k2",
                      () -> {
                        entered2.countDown();
                        release2.await(5, TimeUnit.SECONDS);
                        return "stale-v2";
                      }));
      assertThat(entered2.await(5, TimeUnit.SECONDS)).isTrue();
      cache.invalidateAll();
      release2.countDown();
      assertThat(load2.get()).isEqualTo("stale-v2");
      assertThat(cache.getIfPresent("k2")).isEmpty();

      cache.put("a", "1");
      cache.put("b", "2");
      clock.advance(Duration.ofSeconds(11));
      cache.put("c", "3");
      assertThat(cache.stats().evictions()).isZero();
    }
  }
}
