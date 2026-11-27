package io.kestrel.scheduling;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.kestrel.observability.HealthCheck;
import io.kestrel.observability.HealthResult;

/** {@link HealthCheck} probe reporting {@link Scheduler} liveness and execution metrics. */
public final class SchedulerHealthCheck implements HealthCheck {

  private final Scheduler scheduler;

  private SchedulerHealthCheck(Scheduler scheduler) {
    this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
  }

  /**
   * Creates a {@link SchedulerHealthCheck} for {@code scheduler}.
   *
   * @param scheduler Scheduler instance to probe.
   * @return A {@link HealthCheck} reporting scheduler liveness and task stats.
   */
  public static SchedulerHealthCheck of(Scheduler scheduler) {
    return new SchedulerHealthCheck(scheduler);
  }

  @Override
  public HealthResult check() {
    List<TaskStats> snapshot = scheduler.snapshot();
    long activeRuns = snapshot.stream().filter(TaskStats::running).count();
    long totalRuns = snapshot.stream().mapToLong(TaskStats::runCount).sum();
    long totalFailures = snapshot.stream().mapToLong(TaskStats::failureCount).sum();
    long totalSkipped = snapshot.stream().mapToLong(TaskStats::skippedCount).sum();
    Map<String, Object> details =
        Map.of(
            "tasks", snapshot.size(),
            "activeRuns", activeRuns,
            "totalRuns", totalRuns,
            "totalFailures", totalFailures,
            "totalSkipped", totalSkipped);
    if (scheduler.isClosed()) {
      return HealthResult.down(Map.of("reason", "scheduler is closed", "tasks", snapshot.size()));
    }
    if (!scheduler.isRunning()) {
      return HealthResult.down(
          Map.of("reason", "scheduler is not started", "tasks", snapshot.size()));
    }
    return HealthResult.up(details);
  }
}
