package io.kestrel.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Kestrel;
import io.kestrel.TraceContext;

import org.junit.jupiter.api.Test;

class SchedulerTest {

  @Test
  void runsPeriodicTaskOnVirtualThreadWithFreshTraceContext() throws InterruptedException {
    CountDownLatch ranTwice = new CountDownLatch(2);
    AtomicBoolean allVirtual = new AtomicBoolean(true);
    AtomicBoolean allTraced = new AtomicBoolean(true);

    try (Scheduler scheduler =
        Scheduler.builder()
            .every(
                "heartbeat",
                Duration.ofMillis(20),
                () -> {
                  allVirtual.compareAndSet(true, Thread.currentThread().isVirtual());
                  allTraced.compareAndSet(true, TraceContext.CURRENT.isBound());
                  ranTwice.countDown();
                })
            .build()) {
      scheduler.start();
      assertThat(scheduler.isRunning()).isTrue();
      assertThat(scheduler.isClosed()).isFalse();
      assertThat(ranTwice.await(3, TimeUnit.SECONDS)).isTrue();
    }

    assertThat(allVirtual).isTrue();
    assertThat(allTraced).isTrue();
  }

  @Test
  void skipIfRunningSkipsOverlappingTriggersWhileAllowConcurrentPermitsThem()
      throws InterruptedException {
    CountDownLatch firstEntered = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    AtomicInteger skipTaskRuns = new AtomicInteger();

    CountDownLatch twoConcurrent = new CountDownLatch(2);
    CountDownLatch releaseConcurrent = new CountDownLatch(1);

    try (Scheduler scheduler =
        Scheduler.builder()
            .task(
                "exclusive",
                cfg ->
                    cfg.every(Duration.ofMillis(15))
                        .overlap(OverlapPolicy.SKIP_IF_RUNNING)
                        .run(
                            () -> {
                              skipTaskRuns.incrementAndGet();
                              firstEntered.countDown();
                              awaitLatch(releaseFirst);
                            }))
            .task(
                "parallel",
                cfg ->
                    cfg.every(Duration.ofMillis(15))
                        .overlap(OverlapPolicy.ALLOW_CONCURRENT)
                        .run(
                            () -> {
                              twoConcurrent.countDown();
                              awaitLatch(releaseConcurrent);
                            }))
            .build()) {
      scheduler.start();
      assertThat(firstEntered.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(twoConcurrent.await(2, TimeUnit.SECONDS)).isTrue();
      Thread.sleep(60);

      TaskStats exclusiveStats = scheduler.stats("exclusive").orElseThrow();
      assertThat(exclusiveStats.running()).isTrue();
      assertThat(exclusiveStats.skippedCount()).isGreaterThanOrEqualTo(1L);
      assertThat(skipTaskRuns.get()).isEqualTo(1);

      releaseFirst.countDown();
      releaseConcurrent.countDown();
    }
  }

  @Test
  void fixedDelayAndCronSchedulingAndTriggerNowWork() throws InterruptedException {
    CountDownLatch fixedDelayRan = new CountDownLatch(2);
    AtomicInteger triggerRuns = new AtomicInteger();

    Clock fixedClock = Clock.fixed(Instant.parse("2026-05-10T10:00:00Z"), ZoneOffset.UTC);
    try (Scheduler scheduler =
        Scheduler.builder()
            .clock(fixedClock)
            .fixedDelay("drain", Duration.ofMillis(15), fixedDelayRan::countDown)
            .cron("nightly", "0 2 * * *", ZoneOffset.UTC, triggerRuns::incrementAndGet)
            .build()) {
      scheduler.triggerNow("nightly");
      assertThat(triggerRuns.get()).isEqualTo(1);

      scheduler.start();
      assertThat(fixedDelayRan.await(2, TimeUnit.SECONDS)).isTrue();

      TaskStats nightly = scheduler.stats("nightly").orElseThrow();
      assertThat(nightly.runCount()).isEqualTo(1L);
      assertThat(nightly.lastStartedAt()).isEqualTo(Instant.parse("2026-05-10T10:00:00Z"));
      assertThat(scheduler.stats("missing")).isEmpty();
      assertThatThrownBy(() -> scheduler.triggerNow("missing"))
          .isInstanceOf(IllegalArgumentException.class);
    }

    // Verify real cron timer dispatch fires when next minute boundary is 40ms away
    Clock nearMinuteClock = Clock.fixed(Instant.parse("2026-05-10T10:00:59.960Z"), ZoneOffset.UTC);
    CountDownLatch cronFired = new CountDownLatch(1);
    try (Scheduler cronScheduler =
        Scheduler.builder()
            .clock(nearMinuteClock)
            .cron("per-minute", "* * * * *", ZoneOffset.UTC, cronFired::countDown)
            .build()) {
      cronScheduler.start();
      assertThat(cronFired.await(2, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void uncaughtExceptionIsIsolatedAndRecordedInStats() {
    AtomicInteger calls = new AtomicInteger();
    try (Scheduler scheduler =
        Scheduler.builder()
            .every(
                "flaky",
                Duration.ofMinutes(5),
                () -> {
                  if (calls.incrementAndGet() == 1) {
                    throw new IllegalStateException("transient failure");
                  }
                  if (calls.get() == 2) {
                    throw new IllegalArgumentException();
                  }
                })
            .build()) {
      scheduler.triggerNow("flaky");
      TaskStats first = scheduler.stats("flaky").orElseThrow();
      assertThat(first.lastError()).isEqualTo("transient failure");

      scheduler.triggerNow("flaky");
      TaskStats second = scheduler.stats("flaky").orElseThrow();
      assertThat(second.failureCount()).isEqualTo(2L);
      assertThat(second.lastError()).isEqualTo("IllegalArgumentException");

      scheduler.triggerNow("flaky");
      TaskStats third = scheduler.stats("flaky").orElseThrow();
      assertThat(third.runCount()).isEqualTo(3L);
      assertThat(third.failureCount()).isEqualTo(2L);
      assertThat(third.lastDuration()).isNotNull();
      assertThat(third.lastCompletedAt()).isNotNull();
    }
  }

  @Test
  void stopDrainsInFlightTasksAndInterruptsOnTimeout() throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch finished = new CountDownLatch(1);

    Scheduler drainScheduler =
        Scheduler.builder()
            .every(
                "graceful",
                Duration.ofMinutes(5),
                () -> {
                  started.countDown();
                  try {
                    Thread.sleep(60);
                    finished.countDown();
                  } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                  }
                })
            .build();
    Thread.ofVirtual().start(() -> drainScheduler.triggerNow("graceful"));
    assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
    drainScheduler.stop(Duration.ofSeconds(2));
    assertThat(finished.await(2, TimeUnit.SECONDS)).isTrue();
    assertThat(drainScheduler.isClosed()).isTrue();

    CountDownLatch stuckStarted = new CountDownLatch(1);
    CountDownLatch stuckInterrupted = new CountDownLatch(1);
    Scheduler timeoutScheduler =
        Scheduler.builder()
            .every(
                "stuck",
                Duration.ofMinutes(5),
                () -> {
                  stuckStarted.countDown();
                  try {
                    Thread.sleep(Duration.ofSeconds(10));
                  } catch (InterruptedException e) {
                    stuckInterrupted.countDown();
                    Thread.currentThread().interrupt();
                  }
                })
            .build();
    Thread.ofVirtual().start(() -> timeoutScheduler.triggerNow("stuck"));
    assertThat(stuckStarted.await(2, TimeUnit.SECONDS)).isTrue();
    timeoutScheduler.stop(Duration.ofMillis(30));
    assertThat(stuckInterrupted.await(2, TimeUnit.SECONDS)).isTrue();
    assertThatThrownBy(timeoutScheduler::start).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> timeoutScheduler.triggerNow("stuck"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void integratesWithKestrelLifecycleAndRejectsInvalidConfigurations() throws InterruptedException {
    CountDownLatch ran = new CountDownLatch(1);
    Scheduler scheduler =
        Scheduler.builder()
            .task(
                "kestrel-job",
                cfg ->
                    cfg.every(Duration.ofMillis(20))
                        .initialDelay(Duration.ofMillis(5))
                        .run(ran::countDown))
            .build();

    Kestrel server = Kestrel.create().port(0).addComponent(scheduler).start();
    try {
      assertThat(scheduler.isRunning()).isTrue();
      assertThat(ran.await(2, TimeUnit.SECONDS)).isTrue();
      scheduler.start(); // idempotent while running
      assertThat(scheduler.snapshot()).hasSize(1);
    } finally {
      server.stop();
    }
    assertThat(scheduler.isClosed()).isTrue();

    // Repeated fixed-delay ticks reschedule cleanly and shut down without leaking or throwing
    AtomicInteger delayRuns = new AtomicInteger();
    Scheduler fixedDelayScheduler =
        Scheduler.builder()
            .task(
                "delay-job",
                cfg -> cfg.fixedDelay(Duration.ofMillis(10)).run(delayRuns::incrementAndGet))
            .build();
    fixedDelayScheduler.start();
    try {
      long deadline = System.currentTimeMillis() + 2000;
      while (delayRuns.get() < 3 && System.currentTimeMillis() < deadline) {
        Thread.sleep(10);
      }
      assertThat(delayRuns.get()).isGreaterThanOrEqualTo(3);
    } finally {
      fixedDelayScheduler.stop(Duration.ofSeconds(1));
    }

    assertThatThrownBy(() -> Scheduler.builder().every(" ", Duration.ofSeconds(1), () -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .every("dup", Duration.ofSeconds(1), () -> {})
                    .every("dup", Duration.ofSeconds(2), () -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Scheduler.builder().every("zero", Duration.ZERO, () -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Scheduler.builder().fixedDelay("zeroDelay", Duration.ZERO, () -> {}))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "dupFixed",
                        cfg ->
                            cfg.every(Duration.ofSeconds(1))
                                .fixedDelay(Duration.ofSeconds(1))
                                .run(() -> {})))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "negInit",
                        cfg ->
                            cfg.every(Duration.ofSeconds(1))
                                .initialDelay(Duration.ofSeconds(-1))
                                .run(() -> {})))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Scheduler.builder().task("noTrigger", cfg -> cfg.run(() -> {})))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () -> Scheduler.builder().task("noRun", cfg -> cfg.every(Duration.ofSeconds(1))))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "twoTriggers",
                        cfg -> cfg.every(Duration.ofSeconds(1)).cron("* * * * *").run(() -> {})))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "cronDelay",
                        cfg ->
                            cfg.cron("* * * * *")
                                .initialDelay(Duration.ofSeconds(5))
                                .run(() -> {})))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "fixedConcurrent",
                        cfg ->
                            cfg.fixedDelay(Duration.ofSeconds(1))
                                .overlap(OverlapPolicy.ALLOW_CONCURRENT)
                                .run(() -> {})))
        .isInstanceOf(IllegalStateException.class);
  }

  private static void awaitLatch(CountDownLatch latch) {
    try {
      latch.await(2, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
