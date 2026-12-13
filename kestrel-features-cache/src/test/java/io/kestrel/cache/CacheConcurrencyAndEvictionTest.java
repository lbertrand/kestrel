package io.kestrel.cache;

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
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CacheConcurrencyAndEvictionTest {

  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(1_000_000L);

    void advance(Duration d) {
      millis.addAndGet(d.toMillis());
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
  }

  @Test
  void rejectsSubMillisecondTtlAndPutAfterClose() {
    assertThatThrownBy(() -> Cache.builder("bad").ttl(Duration.ofNanos(500)))
        .isInstanceOf(IllegalArgumentException.class);

    Cache<String, String> cache = Cache.<String, String>builder("c").build();
    cache.close();
    cache.put("k1", "v1");
    assertThat(cache.size()).isZero();
    assertThat(cache.getIfPresent("k1")).isEmpty();
  }

  @Test
  void putInvalidatesInFlightLoaderAndPeriodicSweepCleansExpiredEntries() throws Exception {
    MutableClock clock = new MutableClock();
    Cache<String, String> cache =
        Cache.<String, String>builder("fenced").ttl(Duration.ofSeconds(10)).clock(clock).build();

    CountDownLatch loaderStarted = new CountDownLatch(1);
    CountDownLatch putFinished = new CountDownLatch(1);
    try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<String> loadFuture =
          exec.submit(
              () ->
                  cache.get(
                      "k1",
                      () -> {
                        loaderStarted.countDown();
                        if (!putFinished.await(5, TimeUnit.SECONDS)) {
                          throw new IllegalStateException("timed out");
                        }
                        return "stale-loaded";
                      }));
      assertThat(loaderStarted.await(5, TimeUnit.SECONDS)).isTrue();
      cache.put("k1", "fresh-put");
      putFinished.countDown();
      assertThat(loadFuture.get(5, TimeUnit.SECONDS)).isEqualTo("stale-loaded");
    }
    assertThat(cache.getIfPresent("k1")).contains("fresh-put");

    // Populate 10 entries, advance clock past TTL, then perform 256 writes to trigger periodic
    // sweep
    for (int i = 0; i < 10; i++) {
      cache.put("exp-" + i, "v");
    }
    clock.advance(Duration.ofSeconds(15));
    for (int i = 0; i < 260; i++) {
      cache.put("hot", "v" + i);
    }
    assertThat(cache.size()).isEqualTo(1);
    cache.close();
  }

  @Test
  void concurrentPutsConvergeWithinMaxSize() throws Exception {
    Cache<String, Integer> cache =
        Cache.<String, Integer>builder("bounded").maxSize(32).ttl(Duration.ofMinutes(5)).build();
    try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> futures = new ArrayList<>();
      for (int t = 0; t < 8; t++) {
        final int tid = t;
        futures.add(
            exec.submit(
                () -> {
                  for (int i = 0; i < 64; i++) {
                    cache.put("k-" + tid + "-" + i, i);
                  }
                }));
      }
      for (Future<?> f : futures) {
        f.get(5, TimeUnit.SECONDS);
      }
    }
    assertThat(cache.size()).isLessThanOrEqualTo(32);
    cache.close();
    cache.close();
  }

  @Test
  void invalidateAllFencesInFlightLoadAndEnforcesMaxSizeAndMinTtlOnLoad() throws Exception {
    Cache<String, String> cache =
        Cache.<String, String>builder("min-ttl").maxSize(2).ttl(Duration.ofSeconds(10)).build();
    Cache<String, String> minTtlCache =
        Cache.<String, String>builder("exact-1ms").ttl(Duration.ofMillis(1)).build();
    assertThat(minTtlCache.get("x", () -> "y")).isEqualTo("y");
    minTtlCache.close();
    assertThat(minTtlCache.getIfPresent("x")).isEmpty();
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Cache.<String, String>builder("sub-ms").ttl(Duration.ofNanos(999_999L)))
        .isInstanceOf(IllegalArgumentException.class);

    // Periodic sweep on 256th executeLoad purges expired entries
    var sweepClock = new MutableClock();
    Cache<String, String> sweepCache =
        Cache.<String, String>builder("sweep-load")
            .maxSize(500)
            .ttl(Duration.ofSeconds(5))
            .clock(sweepClock)
            .build();
    sweepCache.put("stale", "v");
    sweepClock.advance(Duration.ofSeconds(10));
    for (int i = 0; i < 256; i++) {
      String key = "l-" + i;
      sweepCache.get(key, () -> key);
    }
    assertThat(sweepCache.size()).isEqualTo(256);
    assertThat(sweepCache.getIfPresent("stale")).isEmpty();
    sweepCache.close();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<String> loaded =
          exec.submit(
              () ->
                  cache.get(
                      "k1",
                      () -> {
                        started.countDown();
                        try {
                          release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                          Thread.currentThread().interrupt();
                        }
                        return "stale";
                      }));
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      cache.invalidateAll();
      release.countDown();
      assertThat(loaded.get(5, TimeUnit.SECONDS)).isEqualTo("stale");
    }
    assertThat(cache.getIfPresent("k1")).isEmpty();

    assertThat(cache.get("a", () -> "1")).isEqualTo("1");
    assertThat(cache.get("b", () -> "2")).isEqualTo("2");
    assertThat(cache.get("c", () -> "3")).isEqualTo("3");
    assertThat(cache.size()).isEqualTo(2);
    assertThat(cache.stats().evictions()).isGreaterThanOrEqualTo(1);

    // Interrupt while awaiting singleflight in-flight load
    CountDownLatch blockStarted = new CountDownLatch(1);
    CountDownLatch blockRelease = new CountDownLatch(1);
    try (var exec2 = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<String> owner =
          exec2.submit(
              () ->
                  cache.get(
                      "block",
                      () -> {
                        blockStarted.countDown();
                        try {
                          blockRelease.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                          Thread.currentThread().interrupt();
                        }
                        return "ok";
                      }));
      assertThat(blockStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Thread.currentThread().interrupt();
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> cache.get("block", () -> "other"))
          .isInstanceOf(IllegalStateException.class);
      assertThat(Thread.interrupted()).isTrue();
      blockRelease.countDown();
      assertThat(owner.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
    }
    cache.close();
  }
}
