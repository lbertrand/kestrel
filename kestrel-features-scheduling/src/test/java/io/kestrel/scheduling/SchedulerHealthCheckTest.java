package io.kestrel.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import io.kestrel.observability.HealthResult;
import io.kestrel.observability.HealthStatus;

import org.junit.jupiter.api.Test;

class SchedulerHealthCheckTest {

  @Test
  void reportsLifecycleTransitionsAccurately() {
    Scheduler scheduler =
        Scheduler.builder()
            .task(
                "tick",
                cfg ->
                    cfg.every(Duration.ofMinutes(5))
                        .initialDelay(Duration.ofMinutes(5))
                        .run(() -> {}))
            .build();
    SchedulerHealthCheck check = SchedulerHealthCheck.of(scheduler);

    HealthResult beforeStart = check.check();
    assertThat(beforeStart.status()).isEqualTo(HealthStatus.DOWN);
    assertThat(beforeStart.details()).containsEntry("reason", "scheduler is not started");

    scheduler.start();
    scheduler.triggerNow("tick");
    HealthResult whileRunning = check.check();
    assertThat(whileRunning.status()).isEqualTo(HealthStatus.UP);
    assertThat(whileRunning.details())
        .containsEntry("tasks", 1)
        .containsEntry("totalRuns", 1L)
        .containsEntry("totalFailures", 0L);

    scheduler.close();
    HealthResult afterClose = check.check();
    assertThat(afterClose.status()).isEqualTo(HealthStatus.DOWN);
    assertThat(afterClose.details()).containsEntry("reason", "scheduler is closed");
  }
}
