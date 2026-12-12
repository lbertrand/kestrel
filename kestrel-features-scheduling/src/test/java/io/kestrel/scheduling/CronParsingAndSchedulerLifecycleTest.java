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
}
