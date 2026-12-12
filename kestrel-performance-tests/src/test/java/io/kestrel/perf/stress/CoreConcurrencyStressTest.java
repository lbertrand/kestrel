package io.kestrel.perf.stress;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Kestrel;
import io.kestrel.cache.Cache;
import io.kestrel.concurrency.Bulkhead;
import io.kestrel.concurrency.BulkheadFullException;
import io.kestrel.concurrency.TaskScope;
import io.kestrel.http.SseEvent;
import io.kestrel.perf.audit.JfrAuditAnalyzer;
import io.kestrel.perf.audit.JfrAuditReport;
import io.kestrel.ratelimit.RateLimiter;

import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;

/**
 * High-contention virtual-thread stress tests for core concurrency primitives, verified with live
 * JFR {@code jdk.VirtualThreadPinned} auditing.
 */
class CoreConcurrencyStressTest {

  @Test
  void bulkheadAndTaskScopeUnderHighVirtualThreadContentionZeroPinning() throws Exception {
    JfrAuditReport report =
        runWithJfrPinningAudit(
            () -> {
              Bulkhead bulkhead = Bulkhead.of("stress-bh", 8, Duration.ofMillis(25));
              AtomicInteger active = new AtomicInteger();
              AtomicInteger maxActive = new AtomicInteger();
              AtomicInteger succeeded = new AtomicInteger();
              runVirtualBurst(
                  300,
                  idx -> {
                    try {
                      bulkhead.executeVoid(
                          () -> {
                            int now = active.incrementAndGet();
                            maxActive.accumulateAndGet(now, Math::max);
                            try {
                              Thread.sleep(5);
                            } catch (InterruptedException ignored) {
                              Thread.currentThread().interrupt();
                            } finally {
                              active.decrementAndGet();
                            }
                          });
                      succeeded.incrementAndGet();
                    } catch (BulkheadFullException ignored) {
                      // Expected under saturation
                    }
                  });
              assertThat(maxActive.get()).isBetween(1, 8);
              assertThat(bulkhead.activeCount()).isZero();
              assertThat(bulkhead.availablePermits()).isEqualTo(8);
              assertThat(succeeded.get()).isPositive();

              AtomicInteger scopeRuns = new AtomicInteger();
              runVirtualBurst(
                  150,
                  idx -> {
                    var pair = TaskScope.all(Duration.ofMillis(500), () -> idx, () -> idx + 1);
                    if (pair.first() + pair.second() != idx * 2 + 1) {
                      throw new AssertionError("Unexpected TaskScope sum");
                    }
                    scopeRuns.incrementAndGet();
                  });
              assertThat(scopeRuns.get()).isEqualTo(150);
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void rateLimiterBurstAccountingAndBoundedKeyChurnZeroPinning() throws Exception {
    JfrAuditReport report =
        runWithJfrPinningAudit(
            () -> {
              RateLimiter shared =
                  RateLimiter.builder()
                      .permits(50)
                      .period(Duration.ofMinutes(1))
                      .burst(50)
                      .maxTrackedKeys(64)
                      .build();
              AtomicInteger allowed = new AtomicInteger();
              runVirtualBurst(
                  200,
                  idx -> {
                    for (int i = 0; i < 10; i++) {
                      if (shared.tryAcquire("hot-key").allowed()) {
                        allowed.incrementAndGet();
                      }
                    }
                  });
              assertThat(allowed.get()).isEqualTo(50);

              RateLimiter churn =
                  RateLimiter.builder()
                      .permits(10)
                      .period(Duration.ofMinutes(1))
                      .maxTrackedKeys(512)
                      .build();
              runVirtualBurst(
                  200,
                  idx -> {
                    for (int i = 0; i < 40; i++) {
                      churn.tryAcquire("k-" + idx + "-" + i);
                    }
                  });
              assertThat(churn.trackedKeyCount()).isLessThanOrEqualTo(512);
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void cacheSingleflightCoalescingAndBoundedEvictionZeroPinning() throws Exception {
    JfrAuditReport report =
        runWithJfrPinningAudit(
            () -> {
              try (Cache<String, String> cache =
                  Cache.<String, String>builder("stress-cache")
                      .maxSize(128)
                      .ttl(Duration.ofMinutes(5))
                      .build()) {
                AtomicInteger loaderCalls = new AtomicInteger();
                runVirtualBurst(
                    300,
                    idx -> {
                      String val =
                          cache.get(
                              "shared",
                              () -> {
                                loaderCalls.incrementAndGet();
                                Thread.sleep(20);
                                return "singleflight-ok";
                              });
                      if (!"singleflight-ok".equals(val)) {
                        throw new AssertionError("Unexpected cache value: " + val);
                      }
                    });
                assertThat(loaderCalls.get()).isEqualTo(1);

                runVirtualBurst(
                    200,
                    idx -> {
                      for (int i = 0; i < 20; i++) {
                        int iter = i;
                        String key = "item-" + ((idx * 7 + iter) % 1000);
                        try {
                          cache.get(
                              key,
                              () -> {
                                if ((idx + iter) % 19 == 0) {
                                  throw new IllegalStateException("transient");
                                }
                                return "v-" + key;
                              });
                        } catch (RuntimeException ignored) {
                          // Expected transient failure
                        }
                      }
                    });
                assertThat(cache.size()).isLessThanOrEqualTo(128);
              }
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  @Test
  void sseEmitterHandlesConcurrentStreamsAndAbruptDisconnectsZeroPinning() throws Exception {
    JfrAuditReport report =
        runWithJfrPinningAudit(
            () -> {
              Kestrel app =
                  Kestrel.create()
                      .routes(
                          r ->
                              r.get(
                                  "/sse",
                                  (req, res) ->
                                      res.sse(
                                          emitter -> {
                                            for (int i = 0; i < 10; i++) {
                                              emitter.send(SseEvent.of("tick", "msg-" + i));
                                              try {
                                                Thread.sleep(5);
                                              } catch (InterruptedException ignored) {
                                                Thread.currentThread().interrupt();
                                                break;
                                              }
                                            }
                                          })))
                      .build();
              app.start(0);
              try (HttpClient client = HttpClient.newHttpClient()) {
                URI uri = URI.create("http://localhost:" + app.actualPort() + "/sse");
                runVirtualBurst(
                    30,
                    idx -> {
                      try {
                        HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
                        var resp = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                        try (var in = resp.body()) {
                          if (idx % 2 == 0) {
                            in.readNBytes(16);
                          } else {
                            in.readAllBytes();
                          }
                        }
                      } catch (Exception ignored) {
                        // Abrupt close expected for half the clients
                      }
                    });
              } finally {
                app.stop();
              }
              return null;
            });
    assertThat(report.virtualThreads().pinnedOver20MsCount())
        .as("pinning hotspots: %s", report.virtualThreads().pinningHotspots())
        .isZero();
  }

  static void runVirtualBurst(int threads, IntConsumerEx action) throws Exception {
    CountDownLatch ready = new CountDownLatch(threads);
    CountDownLatch go = new CountDownLatch(1);
    List<Thread> started = new ArrayList<>(threads);
    List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
    for (int i = 0; i < threads; i++) {
      int idx = i;
      Thread t =
          Thread.ofVirtual()
              .start(
                  () -> {
                    ready.countDown();
                    try {
                      go.await();
                      action.accept(idx);
                    } catch (Throwable ex) {
                      errors.add(ex);
                    }
                  });
      started.add(t);
    }
    ready.await();
    go.countDown();
    for (Thread t : started) {
      t.join(Duration.ofSeconds(30));
      assertThat(t.isAlive()).as("virtual thread leaked/hung").isFalse();
    }
    assertThat(errors).isEmpty();
  }

  static JfrAuditReport runWithJfrPinningAudit(Callable<Void> work) throws Exception {
    Path jfrFile = Files.createTempFile("kestrel-stress-", ".jfr");
    try {
      try (Recording recording = new Recording()) {
        recording.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ofMillis(20));
        recording.enable("jdk.VirtualThreadStart");
        recording.start();
        work.call();
        recording.stop();
        recording.dump(jfrFile);
      }
      return JfrAuditAnalyzer.analyze(jfrFile);
    } finally {
      Files.deleteIfExists(jfrFile);
    }
  }

  @FunctionalInterface
  interface IntConsumerEx {
    void accept(int index) throws Exception;
  }
}
