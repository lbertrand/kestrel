package io.kestrel;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.jspecify.annotations.Nullable;

/**
 * Immutable request trace context bound per-request via Java 25 {@link ScopedValue}.
 *
 * <p>Propagates W3C {@code traceparent} / {@code X-Trace-Id} identifiers cleanly across virtual
 * threads without {@link ThreadLocal} leakage.
 */
public record TraceContext(String traceId, String spanId, @Nullable String parentSpanId) {

  /** Fallback trace identifier returned when no {@link TraceContext} is bound. */
  public static final String NONE = "none";

  /** Scoped value holding the active {@link TraceContext} for the current request scope. */
  public static final ScopedValue<TraceContext> CURRENT = ScopedValue.newInstance();

  private static final HexFormat HEX = HexFormat.of();
  private static final int TRACE_ID_BYTES = 16;
  private static final int SPAN_ID_BYTES = 8;
  private static final int TRACE_ID_HEX_LEN = 32;
  private static final int SPAN_ID_HEX_LEN = 16;

  /** Validates and normalizes trace context identifiers. */
  public TraceContext {
    if (traceId == null || traceId.isBlank()) {
      throw new IllegalArgumentException("traceId must not be null or blank");
    }
    if (spanId == null || spanId.isBlank()) {
      throw new IllegalArgumentException("spanId must not be null or blank");
    }
    traceId = traceId.trim();
    spanId = spanId.trim();
    parentSpanId = (parentSpanId == null || parentSpanId.isBlank()) ? null : parentSpanId.trim();
  }

  /** Returns the currently bound {@link TraceContext}, if any. */
  public static Optional<TraceContext> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }

  /** Returns the active trace ID, or {@link #NONE} if no context is bound. */
  public static String currentTraceId() {
    return CURRENT.isBound() ? CURRENT.get().traceId() : NONE;
  }

  /** Creates a fresh {@link TraceContext} with generated W3C trace and span IDs. */
  public static TraceContext create() {
    return new TraceContext(generateHexId(TRACE_ID_BYTES), generateHexId(SPAN_ID_BYTES), null);
  }

  /**
   * Parses a W3C {@code traceparent} header ({@code <ver>-<traceId>-<parentId>-<flags>}).
   *
   * @param header The raw {@code traceparent} header value.
   * @return A {@link TraceContext} with a fresh child span ID, or empty if malformed.
   */
  public static Optional<TraceContext> fromTraceparent(String header) {
    if (header == null || header.isBlank()) {
      return Optional.empty();
    }
    String[] parts = header.trim().toLowerCase(Locale.ROOT).split("-");
    if (parts.length != 4) {
      return Optional.empty();
    }
    String version = parts[0];
    String parsedTraceId = parts[1];
    String parsedParentId = parts[2];
    String flags = parts[3];
    if (!isValidHex(version, 2)
        || "ff".equals(version)
        || !isValidNonZeroHex(parsedTraceId, TRACE_ID_HEX_LEN)
        || !isValidNonZeroHex(parsedParentId, SPAN_ID_HEX_LEN)
        || !isValidHex(flags, 2)) {
      return Optional.empty();
    }
    return Optional.of(
        new TraceContext(parsedTraceId, generateHexId(SPAN_ID_BYTES), parsedParentId));
  }

  /**
   * Creates a {@link TraceContext} from a custom trace ID header (e.g., {@code X-Trace-Id}).
   *
   * @param header The raw trace ID header value.
   * @return A {@link TraceContext} preserving the trace ID with a fresh span ID, or empty if blank.
   */
  public static Optional<TraceContext> fromTraceId(String header) {
    if (header == null || header.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(new TraceContext(header.trim(), generateHexId(SPAN_ID_BYTES), null));
  }

  /** Formats this context as a sampled W3C {@code traceparent} header value. */
  public String toTraceparent() {
    return "00-" + traceId + "-" + spanId + "-01";
  }

  /** Returns an immutable structured log context map for this trace context. */
  public Map<String, String> toLogContext() {
    Map<String, String> map = new LinkedHashMap<>();
    map.put("traceId", traceId);
    map.put("spanId", spanId);
    if (parentSpanId != null) {
      map.put("parentSpanId", parentSpanId);
    }
    return Map.copyOf(map);
  }

  /** Executes {@code action} with this {@link TraceContext} bound to {@link #CURRENT}. */
  public void run(Runnable action) {
    ScopedValue.where(CURRENT, this).run(action);
  }

  /** Executes {@code op} with this {@link TraceContext} bound to {@link #CURRENT}. */
  public <R, X extends Throwable> R call(ScopedValue.CallableOp<? extends R, X> op) throws X {
    return ScopedValue.where(CURRENT, this).call(op);
  }

  private static String generateHexId(int byteCount) {
    byte[] bytes = new byte[byteCount];
    ThreadLocalRandom random = ThreadLocalRandom.current();
    do {
      random.nextBytes(bytes);
    } while (isAllZero(bytes));
    return HEX.formatHex(bytes);
  }

  private static boolean isAllZero(byte[] bytes) {
    for (byte b : bytes) {
      if (b != 0) {
        return false;
      }
    }
    return true;
  }

  private static boolean isValidNonZeroHex(String value, int expectedLength) {
    if (!isValidHex(value, expectedLength)) {
      return false;
    }
    for (int i = 0; i < value.length(); i++) {
      if (value.charAt(i) != '0') {
        return true;
      }
    }
    return false;
  }

  private static boolean isValidHex(String value, int expectedLength) {
    if (value.length() != expectedLength) {
      return false;
    }
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      boolean isHex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
      if (!isHex) {
        return false;
      }
    }
    return true;
  }
}
