package io.kestrel.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class CronExpressionTest {

  @Test
  void matchesAndNextAfterStandardExpressions() {
    CronExpression everyFiveMin = CronExpression.parse("*/5 * * * *");
    ZonedDateTime base = ZonedDateTime.of(2026, 5, 10, 14, 2, 30, 0, ZoneOffset.UTC);
    assertThat(everyFiveMin.matches(base)).isFalse();
    assertThat(everyFiveMin.nextAfter(base))
        .isEqualTo(ZonedDateTime.of(2026, 5, 10, 14, 5, 0, 0, ZoneOffset.UTC));
    assertThat(everyFiveMin.expression()).isEqualTo("*/5 * * * *");
    assertThat(everyFiveMin.toString()).isEqualTo("*/5 * * * *");

    CronExpression hourAndMonth = CronExpression.parse("0 12 * 6 *");
    assertThat(hourAndMonth.matches(ZonedDateTime.of(2026, 6, 10, 11, 0, 0, 0, ZoneOffset.UTC)))
        .isFalse();
    assertThat(hourAndMonth.matches(ZonedDateTime.of(2026, 7, 10, 12, 0, 0, 0, ZoneOffset.UTC)))
        .isFalse();
    assertThat(hourAndMonth).isNotEqualTo(everyFiveMin).isNotEqualTo("0 12 * 6 *");
    assertThat(hourAndMonth.hashCode()).isNotEqualTo(everyFiveMin.hashCode());
  }

  @Test
  void supportsNamesRangesListsAndSundaySeven() {
    CronExpression expr = CronExpression.parse("15,45 9-17 * JAN,JUN MON-FRI");
    ZonedDateTime friAfternoon = ZonedDateTime.of(2026, 6, 5, 17, 45, 0, 0, ZoneOffset.UTC);
    assertThat(expr.matches(friAfternoon)).isTrue();
    assertThat(expr.nextAfter(friAfternoon))
        .isEqualTo(ZonedDateTime.of(2026, 6, 8, 9, 15, 0, 0, ZoneOffset.UTC));

    CronExpression sundaySeven = CronExpression.parse("0 12 * * 7");
    ZonedDateTime sunNoon = ZonedDateTime.of(2026, 5, 10, 12, 0, 0, 0, ZoneOffset.UTC);
    assertThat(sundaySeven.matches(sunNoon)).isTrue();
    assertThat(sundaySeven).isEqualTo(CronExpression.parse("0 12 * * SUN"));
    assertThat(sundaySeven.hashCode()).isEqualTo(CronExpression.parse("0 12 * * 0").hashCode());
  }

  @Test
  void combinesDayOfMonthAndDayOfWeekWithOrSemanticsWhenBothRestricted() {
    CronExpression expr = CronExpression.parse("0 8 15 * MON");
    // May 15, 2026 is Friday -> matches DOM
    assertThat(expr.matches(ZonedDateTime.of(2026, 5, 15, 8, 0, 0, 0, ZoneOffset.UTC))).isTrue();
    // May 11, 2026 is Monday -> matches DOW
    assertThat(expr.matches(ZonedDateTime.of(2026, 5, 11, 8, 0, 0, 0, ZoneOffset.UTC))).isTrue();
    // May 12, 2026 is Tuesday -> neither
    assertThat(expr.matches(ZonedDateTime.of(2026, 5, 12, 8, 0, 0, 0, ZoneOffset.UTC))).isFalse();

    CronExpression domOnly = CronExpression.parse("0 8 15 * *");
    assertThat(domOnly.matches(ZonedDateTime.of(2026, 5, 15, 8, 0, 0, 0, ZoneOffset.UTC))).isTrue();
    assertThat(domOnly.matches(ZonedDateTime.of(2026, 5, 11, 8, 0, 0, 0, ZoneOffset.UTC)))
        .isFalse();
  }

  @Test
  void handlesLeapYearAndDstTransitionsAndImpossibleDates() {
    CronExpression leap = CronExpression.parse("0 0 29 2 *");
    ZonedDateTime start = ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    assertThat(leap.nextAfter(start))
        .isEqualTo(ZonedDateTime.of(2028, 2, 29, 0, 0, 0, 0, ZoneOffset.UTC));

    CronExpression impossible = CronExpression.parse("0 0 30 2 *");
    assertThatThrownBy(() -> impossible.nextAfter(start)).isInstanceOf(IllegalStateException.class);

    // US Spring Forward 2026-03-08 02:00 -> 03:00
    CronExpression dailyAtTwo = CronExpression.parse("0 2 * * *");
    ZoneId ny = ZoneId.of("America/New_York");
    ZonedDateTime beforeDst = ZonedDateTime.of(2026, 3, 8, 1, 30, 0, 0, ny);
    ZonedDateTime nextDst = dailyAtTwo.nextAfter(beforeDst);
    assertThat(nextDst).isEqualTo(ZonedDateTime.of(2026, 3, 9, 2, 0, 0, 0, ny));
  }

  @Test
  void rejectsInvalidCronExpressions() {
    assertThatThrownBy(() -> CronExpression.parse("* * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("* * * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("60 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("*/0 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("10-5 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("1, * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("abc * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("/5 * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CronExpression.parse("1- * * * *"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
