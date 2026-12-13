package io.kestrel.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CronParsingAndSchedulerLifecycleTest {

  @Test
  void cronFieldParserFixesDowStepFriSunRangeAndNumericOverflow() {
    CronExpression monWedFri = CronExpression.parse("0 9 * * 1/2");
    // 2026-12-07 is Monday, 2026-12-13 is Sunday
    assertThat(monWedFri.matches(ZonedDateTime.parse("2026-12-07T09:00:00Z"))).isTrue(); // Mon
    assertThat(monWedFri.matches(ZonedDateTime.parse("2026-12-09T09:00:00Z"))).isTrue(); // Wed
    assertThat(monWedFri.matches(ZonedDateTime.parse("2026-12-11T09:00:00Z"))).isTrue(); // Fri
    assertThat(monWedFri.matches(ZonedDateTime.parse("2026-12-13T09:00:00Z"))).isFalse(); // Sun

    CronExpression friToSun = CronExpression.parse("0 9 * * FRI-SUN");
    assertThat(friToSun.matches(ZonedDateTime.parse("2026-12-11T09:00:00Z"))).isTrue(); // Fri
    assertThat(friToSun.matches(ZonedDateTime.parse("2026-12-12T09:00:00Z"))).isTrue(); // Sat
    assertThat(friToSun.matches(ZonedDateTime.parse("2026-12-13T09:00:00Z"))).isTrue(); // Sun
    assertThat(friToSun.matches(ZonedDateTime.parse("2026-12-10T09:00:00Z"))).isFalse(); // Thu

    assertThatThrownBy(() -> CronExpression.parse("9999999999999 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void cronExpressionHandlesDstFallbackDeduplicationAndEightYearSearch() {
    ZoneId ny = ZoneId.of("America/New_York");
    CronExpression dailyAt0130 = CronExpression.parse("30 1 * * *");
    // 2026-11-01 is DST fall-back in America/New_York: 01:30 occurs at -04:00 then -05:00
    ZonedDateTime first0130 = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, ny);
    ZonedDateTime next = dailyAt0130.nextAfter(first0130);
    // Must advance to next day (Nov 2) instead of repeating 01:30 at -05:00 on Nov 1
    assertThat(next.toLocalDate()).isEqualTo(first0130.toLocalDate().plusDays(1));

    // Feb 29 across 2100 (non-leap century year) requires 8-year search window (2096 -> 2104)
    CronExpression leapDay = CronExpression.parse("0 0 29 2 *");
    ZonedDateTime nextLeap = leapDay.nextAfter(ZonedDateTime.parse("2096-02-29T00:00:00Z"));
    assertThat(nextLeap.getYear()).isEqualTo(2104);
  }

  @Test
  void rejectsSubMillisecondIntervalsAndCleansUpTimerOnStartFailure() {
    assertThatThrownBy(
            () ->
                Scheduler.builder().task("tiny", t -> t.every(Duration.ofNanos(500)).run(() -> {})))
        .isInstanceOf(IllegalArgumentException.class);

    Scheduler impossibleCron =
        Scheduler.builder().task("impossible", t -> t.cron("0 0 31 2 *").run(() -> {})).build();
    assertThatThrownBy(impossibleCron::start).isInstanceOf(IllegalStateException.class);
    assertThat(impossibleCron.isClosed()).isTrue();

    // DST fall-back with non-zero seconds/nanos must still advance to next day
    CronExpression dailyAt0130 = CronExpression.parse("30 1 * * *");
    ZonedDateTime first0130WithSeconds =
        ZonedDateTime.parse("2026-11-01T01:30:15.123456789-04:00[America/New_York]");
    assertThat(dailyAt0130.nextAfter(first0130WithSeconds).toLocalDate())
        .isEqualTo(first0130WithSeconds.toLocalDate().plusDays(1));

    // Sunday 7/step parses and advances cleanly
    CronExpression sunStep = CronExpression.parse("0 0 * * 7/2");
    assertThat(sunStep.nextAfter(ZonedDateTime.parse("2026-12-07T00:00:00Z"))).isNotNull();
  }

  @Test
  void cronFieldParserHandlesExactRangeBoundsStepsAndWhitespace() {
    CronExpression exactBounds = CronExpression.parse("0-59/1\t0-23\t1-31\t1-12\t0-6");
    ZonedDateTime base = ZonedDateTime.parse("2026-01-01T00:00:00Z");
    assertThat(exactBounds.nextAfter(base)).isEqualTo(base.plusMinutes(1));
    assertThat(CronExpression.parse("59 23 31 12 0").nextAfter(base)).isNotNull();
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse("60 0 * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse("*/0 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse("5-3 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse("-5 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse("5, * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(CronExpression.parse("5-5 * * * MON-SUN").nextAfter(base)).isNotNull();
    assertThat(CronExpression.parse("5/10 0 1 JAN-MAR/2 MON-WED").nextAfter(base)).isNotNull();
    assertThat(CronExpression.parse("5,10 0 * * *").nextAfter(base).getMinute()).isEqualTo(5);
    assertThat(CronExpression.parse("0 0 1 1 0").nextAfter(base)).isNotNull();
    assertThat(CronExpression.parse("59 23 31 12 7").nextAfter(base)).isNotNull();
    assertThat(CronExpression.parse("*/1 0-0 1-2/1 * *").nextAfter(base)).isNotNull();
    assertThat(CronExpression.parse("0  0  *  *  *").nextAfter(base)).isNotNull();

    for (String bad :
        java.util.List.of(
            "-1 * * * *",
            "60 * * * *",
            "* 24 * * *",
            "* * 0 * *",
            "* * 32 * *",
            "* * * 0 *",
            "* * * 13 *",
            "* * * * 8",
            "*/0 * * * *",
            "5/0 * * * *",
            "1-0 * * * *")) {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> CronExpression.parse(bad))
          .isInstanceOf(IllegalArgumentException.class);
    }

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "bad-every",
                        t -> t.every(java.time.Duration.ofNanos(999_999L)).run(() -> {})))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                Scheduler.builder()
                    .task(
                        "bad-delay",
                        t ->
                            t.every(java.time.Duration.ofMillis(1))
                                .initialDelay(java.time.Duration.ofNanos(-1))
                                .run(() -> {})))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void schedulerTracksStatsTriggersAndCleansUpOnStartStop() throws Exception {
    var entered = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
    Scheduler scheduler =
        Scheduler.builder()
            .task(
                "t1",
                t ->
                    t.every(java.time.Duration.ofMillis(15))
                        .overlap(OverlapPolicy.SKIP_IF_RUNNING)
                        .run(
                            () -> {
                              entered.countDown();
                              try {
                                release.await(2, java.util.concurrent.TimeUnit.SECONDS);
                              } catch (InterruptedException ignored) {
                                Thread.currentThread().interrupt();
                              }
                            }))
            .build();
    scheduler.start();
    scheduler.start();
    assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
    while (scheduler.stats("t1").orElseThrow().skippedCount() == 0L
        && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    release.countDown();
    scheduler.stop(java.time.Duration.ofSeconds(1));
    scheduler.stop(java.time.Duration.ofSeconds(1));
    var stats = scheduler.stats("t1").orElseThrow();
    assertThat(stats.runCount()).isGreaterThanOrEqualTo(1L);
    assertThat(stats.skippedCount()).isGreaterThanOrEqualTo(1L);
    assertThat(stats.lastStartedAt()).isNotNull();
    assertThat(stats.lastCompletedAt()).isNotNull();

    // Stop timeout interrupts long-running task and releases drainLock for other threads
    var slowEntered = new java.util.concurrent.CountDownLatch(1);
    var slowInterrupted = new java.util.concurrent.CountDownLatch(1);
    Scheduler slow =
        Scheduler.builder()
            .task(
                "slow",
                t ->
                    t.every(java.time.Duration.ofHours(1))
                        .run(
                            () -> {
                              slowEntered.countDown();
                              try {
                                Thread.sleep(5_000);
                              } catch (InterruptedException ignored) {
                                slowInterrupted.countDown();
                                Thread.currentThread().interrupt();
                              }
                            }))
            .build();
    slow.start();
    assertThat(slowEntered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    slow.stop(java.time.Duration.ofMillis(25));
    assertThat(slowInterrupted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    Thread check = Thread.ofVirtual().start(() -> slow.stop(java.time.Duration.ofMillis(10)));
    check.join(2_000);
    assertThat(check.isAlive()).isFalse();
  }

  @Test
  void cronSunRangeTriggerNowFixedDelayAndFastDrainWork() throws Exception {
    var nextSun =
        CronExpression.parse("0 0 * * 0-SUN")
            .nextAfter(java.time.ZonedDateTime.parse("2026-06-01T00:00:00Z"));
    assertThat(nextSun.getDayOfWeek()).isEqualTo(java.time.DayOfWeek.SUNDAY);

    var triggerRan = new java.util.concurrent.CountDownLatch(1);
    var fixedCount = new java.util.concurrent.atomic.AtomicInteger();
    Scheduler sched =
        Scheduler.builder()
            .task(
                "on-demand",
                t ->
                    t.every(java.time.Duration.ofHours(1))
                        .initialDelay(java.time.Duration.ofHours(1))
                        .run(
                            () -> {
                              try {
                                Thread.sleep(25);
                              } catch (InterruptedException ex) {
                                Thread.currentThread().interrupt();
                              }
                              triggerRan.countDown();
                            }))
            .task(
                "fixed",
                t -> t.fixedDelay(java.time.Duration.ofMillis(10)).run(fixedCount::incrementAndGet))
            .build();
    sched.start();
    sched.triggerNow("on-demand");
    assertThat(triggerRan.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    assertThat(sched.stats("on-demand").orElseThrow().lastDuration().toMillis())
        .isGreaterThanOrEqualTo(10L);
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
    while (fixedCount.get() < 2 && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertThat(fixedCount.get()).isGreaterThanOrEqualTo(2);
    long t0 = System.nanoTime();
    sched.stop(java.time.Duration.ofSeconds(5));
    assertThat(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0))
        .isLessThan(1_500L);
  }

  @Test
  void triggerNowInterruptsCallerAndZeroStopInterruptsTask() throws Exception {
    var entered = new java.util.concurrent.CountDownLatch(1);
    var taskInterrupted = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
    Scheduler sched =
        Scheduler.builder()
            .task(
                "slow",
                t ->
                    t.every(java.time.Duration.ofHours(1))
                        .initialDelay(java.time.Duration.ofHours(1))
                        .run(
                            () -> {
                              entered.countDown();
                              try {
                                release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                              } catch (InterruptedException ex) {
                                taskInterrupted.countDown();
                                Thread.currentThread().interrupt();
                              }
                            }))
            .build();
    sched.start();
    var callerInterrupted = new java.util.concurrent.atomic.AtomicBoolean();
    var threw = new java.util.concurrent.atomic.AtomicBoolean();
    Thread caller =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    sched.triggerNow("slow");
                  } catch (IllegalStateException ex) {
                    threw.set(true);
                    callerInterrupted.set(Thread.currentThread().isInterrupted());
                  }
                });
    assertThat(entered.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    caller.interrupt();
    caller.join(2_000);
    assertThat(threw.get()).isTrue();
    assertThat(callerInterrupted.get()).isTrue();
    sched.stop(java.time.Duration.ZERO);
    assertThat(taskInterrupted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void interruptedStopPreservesCallerFlagAndInterruptsActiveTask() throws Exception {
    var entered2 = new java.util.concurrent.CountDownLatch(1);
    var interrupted2 = new java.util.concurrent.CountDownLatch(1);
    Scheduler sched2 =
        Scheduler.builder()
            .task(
                "slow2",
                t ->
                    t.every(java.time.Duration.ofHours(1))
                        .run(
                            () -> {
                              entered2.countDown();
                              try {
                                Thread.sleep(5_000);
                              } catch (InterruptedException ex) {
                                interrupted2.countDown();
                                Thread.currentThread().interrupt();
                              }
                            }))
            .build();
    sched2.start();
    assertThat(entered2.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    var stopCallerInt = new java.util.concurrent.atomic.AtomicBoolean();
    Thread stopCaller =
        Thread.ofVirtual()
            .start(
                () -> {
                  sched2.stop(java.time.Duration.ofSeconds(5));
                  stopCallerInt.set(Thread.currentThread().isInterrupted());
                });
    Thread.sleep(30);
    stopCaller.interrupt();
    stopCaller.join(2_000);
    assertThat(stopCallerInt.get()).isTrue();
    assertThat(interrupted2.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
  }
}
