package io.kestrel.scheduling;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/** Per-task runtime execution wrapper and lock-free metrics state. */
final class ScheduledTaskState {

  private static final System.Logger LOGGER = System.getLogger(ScheduledTaskState.class.getName());

  private final TaskConfigurator.TaskSpec spec;
  private final Clock clock;
  private final AtomicLong runCount = new AtomicLong();
  private final AtomicLong failureCount = new AtomicLong();
  private final AtomicLong skippedCount = new AtomicLong();
  private final AtomicInteger activeRuns = new AtomicInteger();
  private final AtomicReference<@Nullable Instant> lastStartedAt = new AtomicReference<>();
  private final AtomicReference<@Nullable Instant> lastCompletedAt = new AtomicReference<>();
  private final AtomicReference<@Nullable Duration> lastDuration = new AtomicReference<>();
  private final AtomicReference<@Nullable String> lastError = new AtomicReference<>();
  private final AtomicReference<@Nullable ScheduledFuture<?>> scheduledFuture =
      new AtomicReference<>();

  ScheduledTaskState(TaskConfigurator.TaskSpec spec, Clock clock) {
    this.spec = spec;
    this.clock = clock;
  }

  TaskConfigurator.TaskSpec spec() {
    return spec;
  }

  boolean tryAcquireRunPermit() {
    if (spec.overlap() == OverlapPolicy.ALLOW_CONCURRENT) {
      activeRuns.incrementAndGet();
      return true;
    }
    while (true) {
      int current = activeRuns.get();
      if (current > 0) {
        skippedCount.incrementAndGet();
        return false;
      }
      if (activeRuns.compareAndSet(0, 1)) {
        return true;
      }
    }
  }

  void forceAcquireRunPermit() {
    activeRuns.incrementAndGet();
  }

  void releaseRunPermit() {
    activeRuns.decrementAndGet();
  }

  void setScheduledFuture(@Nullable ScheduledFuture<?> future) {
    scheduledFuture.set(future);
  }

  void cancelScheduledFuture() {
    ScheduledFuture<?> future = scheduledFuture.getAndSet(null);
    if (future != null) {
      future.cancel(false);
    }
  }

  void executeWithTracking() {
    Instant startedAt = clock.instant();
    long startNanos = System.nanoTime();
    lastStartedAt.set(startedAt);
    runCount.incrementAndGet();
    TraceContext trace = TraceContext.create();
    try {
      ScopedValue.where(TraceContext.CURRENT, trace).run(spec.action());
    } catch (Throwable error) {
      failureCount.incrementAndGet();
      String message =
          error.getMessage() != null && !error.getMessage().isBlank()
              ? error.getMessage()
              : error.getClass().getSimpleName();
      lastError.set(message);
      LOGGER.log(
          System.Logger.Level.ERROR,
          "Scheduled task '" + spec.name() + "' failed [traceId=" + trace.traceId() + "]",
          error);
    } finally {
      Duration elapsed = Duration.ofNanos(Math.max(0L, System.nanoTime() - startNanos));
      lastCompletedAt.set(clock.instant());
      lastDuration.set(elapsed);
      activeRuns.decrementAndGet();
    }
  }

  TaskStats snapshot() {
    return new TaskStats(
        spec.name(),
        runCount.get(),
        failureCount.get(),
        skippedCount.get(),
        activeRuns.get() > 0,
        lastStartedAt.get(),
        lastCompletedAt.get(),
        lastDuration.get(),
        lastError.get());
  }
}
