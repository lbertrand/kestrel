package io.kestrel.scheduling;

import java.time.DayOfWeek;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable, zero-reflection 5-field cron expression ({@code minute hour day-of-month month
 * day-of-week}).
 */
public final class CronExpression {

  private static final int MAX_SEARCH_YEARS = 8;

  private final String expression;
  private final long minutes;
  private final int hours;
  private final int daysOfMonth;
  private final int months;
  private final int daysOfWeek;
  private final boolean domWildcard;
  private final boolean dowWildcard;

  private CronExpression(
      String expression,
      long minutes,
      int hours,
      int daysOfMonth,
      int months,
      int daysOfWeek,
      boolean domWildcard,
      boolean dowWildcard) {
    this.expression = expression;
    this.minutes = minutes;
    this.hours = hours;
    this.daysOfMonth = daysOfMonth;
    this.months = months;
    this.daysOfWeek = daysOfWeek;
    this.domWildcard = domWildcard;
    this.dowWildcard = dowWildcard;
  }

  /**
   * Parses a standard 5-field cron expression.
   *
   * @param expression Cron expression in {@code min hour dom month dow} format.
   * @return Parsed immutable {@link CronExpression}.
   * @throws IllegalArgumentException If the syntax or field bounds are invalid.
   */
  public static CronExpression parse(String expression) {
    Objects.requireNonNull(expression, "expression must not be null");
    List<String> fields = splitWhitespace(expression);
    if (fields.size() != 5) {
      throw new IllegalArgumentException(
          "Cron expression must have exactly 5 fields, got "
              + fields.size()
              + ": '"
              + expression
              + "'");
    }
    long minutes = CronFieldParser.parseMask(fields.get(0), 0, 59, Map.of());
    int hours = (int) CronFieldParser.parseMask(fields.get(1), 0, 23, Map.of());
    int daysOfMonth = (int) CronFieldParser.parseMask(fields.get(2), 1, 31, Map.of());
    int months =
        (int) CronFieldParser.parseMask(fields.get(3), 1, 12, CronFieldParser.monthNames());
    int daysOfWeek =
        (int) CronFieldParser.parseMask(fields.get(4), 0, 7, CronFieldParser.weekdayNames());
    boolean domWildcard = "*".equals(fields.get(2));
    boolean dowWildcard = "*".equals(fields.get(4));
    return new CronExpression(
        String.join(" ", fields),
        minutes,
        hours,
        daysOfMonth,
        months,
        daysOfWeek,
        domWildcard,
        dowWildcard);
  }

  /**
   * Returns whether {@code dateTime} matches this cron expression at minute precision.
   *
   * @param dateTime Timestamp to evaluate.
   * @return {@code true} if the timestamp matches.
   */
  public boolean matches(ZonedDateTime dateTime) {
    Objects.requireNonNull(dateTime, "dateTime must not be null");
    return (minutes & (1L << dateTime.getMinute())) != 0L
        && (hours & (1 << dateTime.getHour())) != 0
        && (months & (1 << dateTime.getMonthValue())) != 0
        && matchesDay(dateTime);
  }

  /**
   * Computes the earliest timestamp strictly after {@code after} that matches this cron expression.
   *
   * @param after Reference timestamp.
   * @return Next matching {@link ZonedDateTime}.
   * @throws IllegalStateException If no matching date exists within 4 years.
   */
  public ZonedDateTime nextAfter(ZonedDateTime after) {
    Objects.requireNonNull(after, "after must not be null");
    ZonedDateTime candidate = after.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
    ZonedDateTime limit = after.plusYears(MAX_SEARCH_YEARS);

    while (!candidate.isAfter(limit)) {
      if ((months & (1 << candidate.getMonthValue())) == 0) {
        candidate = candidate.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0);
        continue;
      }
      if (!matchesDay(candidate)) {
        candidate = candidate.plusDays(1).withHour(0).withMinute(0);
        continue;
      }
      if ((hours & (1 << candidate.getHour())) == 0) {
        candidate = candidate.plusHours(1).withMinute(0);
        continue;
      }
      if ((minutes & (1L << candidate.getMinute())) == 0L) {
        candidate = candidate.plusMinutes(1);
        continue;
      }
      if (candidate
          .toLocalDateTime()
          .equals(after.truncatedTo(ChronoUnit.MINUTES).toLocalDateTime())) {
        candidate = candidate.plusMinutes(1);
        continue;
      }
      return candidate;
    }
    throw new IllegalStateException(
        "No matching execution time within " + MAX_SEARCH_YEARS + " years for: " + expression);
  }

  /**
   * Returns the normalized 5-field cron expression string.
   *
   * @return Normalized expression string.
   */
  public String expression() {
    return expression;
  }

  private boolean matchesDay(ZonedDateTime dateTime) {
    boolean domMatch = (daysOfMonth & (1 << dateTime.getDayOfMonth())) != 0;
    boolean dowMatch = (daysOfWeek & (1 << toCronWeekday(dateTime.getDayOfWeek()))) != 0;
    if (domWildcard && dowWildcard) {
      return true;
    }
    if (domWildcard) {
      return dowMatch;
    }
    if (dowWildcard) {
      return domMatch;
    }
    return domMatch || dowMatch;
  }

  private static int toCronWeekday(DayOfWeek dayOfWeek) {
    return dayOfWeek == DayOfWeek.SUNDAY ? 0 : dayOfWeek.getValue();
  }

  private static List<String> splitWhitespace(String text) {
    List<String> tokens = new ArrayList<>(5);
    int length = text.length();
    int start = -1;
    for (int i = 0; i < length; i++) {
      if (Character.isWhitespace(text.charAt(i))) {
        if (start >= 0) {
          tokens.add(text.substring(start, i));
          start = -1;
        }
      } else if (start < 0) {
        start = i;
      }
    }
    if (start >= 0) {
      tokens.add(text.substring(start));
    }
    return tokens;
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof CronExpression that
        && minutes == that.minutes
        && hours == that.hours
        && daysOfMonth == that.daysOfMonth
        && months == that.months
        && daysOfWeek == that.daysOfWeek
        && domWildcard == that.domWildcard
        && dowWildcard == that.dowWildcard;
  }

  @Override
  public int hashCode() {
    return Objects.hash(minutes, hours, daysOfMonth, months, daysOfWeek, domWildcard, dowWildcard);
  }

  @Override
  public String toString() {
    return expression;
  }
}
