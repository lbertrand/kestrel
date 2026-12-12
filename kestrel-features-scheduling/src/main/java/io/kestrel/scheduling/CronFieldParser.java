package io.kestrel.scheduling;

import java.util.Locale;
import java.util.Map;

/** Zero-dependency parser for individual 5-field cron tokens into integer/long bitmasks. */
final class CronFieldParser {

  private static final Map<String, Integer> MONTHS =
      Map.ofEntries(
          Map.entry("JAN", 1),
          Map.entry("FEB", 2),
          Map.entry("MAR", 3),
          Map.entry("APR", 4),
          Map.entry("MAY", 5),
          Map.entry("JUN", 6),
          Map.entry("JUL", 7),
          Map.entry("AUG", 8),
          Map.entry("SEP", 9),
          Map.entry("OCT", 10),
          Map.entry("NOV", 11),
          Map.entry("DEC", 12));

  private static final Map<String, Integer> WEEKDAYS =
      Map.of(
          "SUN", 0,
          "MON", 1,
          "TUE", 2,
          "WED", 3,
          "THU", 4,
          "FRI", 5,
          "SAT", 6);

  private CronFieldParser() {}

  static long parseMask(String field, int min, int max, Map<String, Integer> names) {
    if (field.isEmpty()) {
      throw new IllegalArgumentException("Cron field must not be empty");
    }
    long mask = 0L;
    int start = 0;
    while (start <= field.length()) {
      int comma = field.indexOf(',', start);
      int end = comma < 0 ? field.length() : comma;
      String part = field.substring(start, end);
      if (part.isEmpty()) {
        throw new IllegalArgumentException("Empty list element in cron field: " + field);
      }
      mask |= parsePart(part, min, max, names);
      if (comma < 0) {
        break;
      }
      start = comma + 1;
    }
    return mask;
  }

  static Map<String, Integer> monthNames() {
    return MONTHS;
  }

  static Map<String, Integer> weekdayNames() {
    return WEEKDAYS;
  }

  private static long parsePart(String part, int min, int max, Map<String, Integer> names) {
    int slash = part.indexOf('/');
    String rangeStr = slash < 0 ? part : part.substring(0, slash);
    int step = slash < 0 ? 1 : parseStep(part, slash);
    int effectiveMax = max == 7 ? 6 : max;
    if ("*".equals(rangeStr)) {
      return rangeMask(min, effectiveMax, step, max);
    }
    int dash = rangeStr.indexOf('-');
    if (dash < 0) {
      int value = resolveValue(rangeStr, min, max, names);
      if (max == 7 && value == 7) {
        value = 0;
      }
      int end = slash < 0 ? value : effectiveMax;
      return rangeMask(value, end, step, max);
    }
    return parseRange(rangeStr, dash, part, min, max, step, names);
  }

  private static long parseRange(
      String rangeStr,
      int dash,
      String part,
      int min,
      int max,
      int step,
      Map<String, Integer> names) {
    String startStr = rangeStr.substring(0, dash);
    String endStr = rangeStr.substring(dash + 1);
    if (startStr.isEmpty() || endStr.isEmpty()) {
      throw new IllegalArgumentException("Invalid range in cron field: " + part);
    }
    int rangeStart = resolveValue(startStr, min, max, names);
    int rangeEnd = resolveValue(endStr, min, max, names);
    if (max == 7 && rangeStart > 0 && rangeEnd == 0 && "SUN".equalsIgnoreCase(endStr)) {
      rangeEnd = 7;
    }
    if (rangeStart > rangeEnd) {
      throw new IllegalArgumentException("Cron range start exceeds end: " + part);
    }
    return rangeMask(rangeStart, rangeEnd, step, max);
  }

  private static int parseStep(String part, int slash) {
    String stepStr = part.substring(slash + 1);
    if (stepStr.isEmpty() || slash == 0) {
      throw new IllegalArgumentException("Invalid step syntax in cron field: " + part);
    }
    int step = parseNumber(stepStr);
    if (step <= 0) {
      throw new IllegalArgumentException("Cron step must be positive: " + part);
    }
    return step;
  }

  private static long rangeMask(int start, int end, int step, int max) {
    long mask = 0L;
    for (int i = start; i <= end; i += step) {
      int bit = (max == 7 && i == 7) ? 0 : i;
      mask |= (1L << bit);
    }
    return mask;
  }

  private static int resolveValue(String token, int min, int max, Map<String, Integer> names) {
    Integer named = names.get(token.toUpperCase(Locale.ROOT));
    int value = named != null ? named : parseNumber(token);
    if (value < min || value > max) {
      throw new IllegalArgumentException(
          "Cron value " + token + " out of bounds [" + min + ".." + max + "]");
    }
    return value;
  }

  private static int parseNumber(String token) {
    if (token.isEmpty()) {
      throw new IllegalArgumentException("Empty number in cron field");
    }
    long value = 0L;
    for (int i = 0; i < token.length(); i++) {
      char c = token.charAt(i);
      if (c < '0' || c > '9') {
        throw new IllegalArgumentException("Invalid numeric token in cron field: " + token);
      }
      value = value * 10L + (c - '0');
      if (value > Integer.MAX_VALUE) {
        throw new IllegalArgumentException("Numeric token out of range in cron field: " + token);
      }
    }
    return (int) value;
  }
}
