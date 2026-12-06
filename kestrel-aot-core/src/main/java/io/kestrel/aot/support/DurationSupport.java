package io.kestrel.aot.support;

import java.time.Duration;
import java.time.format.DateTimeParseException;

import com.palantir.javapoet.CodeBlock;

/**
 * Compile-time ISO-8601 {@link Duration} validation and literal code generation helpers replacing
 * runtime {@code Duration.parse(...)} calls.
 */
public final class DurationSupport {

  private DurationSupport() {}

  /** Parses an ISO-8601 duration and requires it to be strictly positive ({@code > 0}). */
  public static Duration parsePositive(String raw, String label) {
    Duration parsed = parse(raw, label);
    if (parsed.isZero() || parsed.isNegative()) {
      throw new IllegalArgumentException(
          label + " must be positive ISO-8601 duration, got: " + raw);
    }
    return parsed;
  }

  /**
   * Parses an ISO-8601 duration and requires {@link Duration#toMillis()} to be at least {@code
   * 1ms}.
   */
  public static Duration parsePositiveMillis(String raw, String label) {
    Duration parsed = parsePositive(raw, label);
    if (parsed.toMillis() < 1L) {
      throw new IllegalArgumentException(
          label + " must be a positive ISO-8601 duration of at least 1ms, got: " + raw);
    }
    return parsed;
  }

  /** Parses an ISO-8601 duration and requires it to be non-negative ({@code >= 0}). */
  public static Duration parseNonNegative(String raw, String label) {
    Duration parsed = parse(raw, label);
    if (parsed.isNegative()) {
      throw new IllegalArgumentException(
          label + " must be non-negative ISO-8601 duration, got: " + raw);
    }
    return parsed;
  }

  /** Emits a compile-time {@link Duration} factory expression with zero runtime string parsing. */
  public static CodeBlock toCodeBlock(Duration duration) {
    if (duration.isZero()) {
      return CodeBlock.of("$T.ZERO", Duration.class);
    }
    long seconds = duration.getSeconds();
    int nanos = duration.getNano();
    if (nanos == 0) {
      return CodeBlock.of("$T.ofSeconds($LL)", Duration.class, seconds);
    }
    if (seconds == 0L && nanos % 1_000_000 == 0) {
      return CodeBlock.of("$T.ofMillis($LL)", Duration.class, nanos / 1_000_000L);
    }
    if (seconds >= 0L && seconds <= (Long.MAX_VALUE / 1_000_000_000L) - 1L) {
      return CodeBlock.of("$T.ofNanos($LL)", Duration.class, duration.toNanos());
    }
    return CodeBlock.of("$T.ofSeconds($LL, $LL)", Duration.class, seconds, (long) nanos);
  }

  private static Duration parse(String raw, String label) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException(label + " must not be blank");
    }
    try {
      return Duration.parse(raw.trim());
    } catch (DateTimeParseException ex) {
      throw new IllegalArgumentException(label + " is not a valid ISO-8601 duration: " + raw, ex);
    }
  }
}
