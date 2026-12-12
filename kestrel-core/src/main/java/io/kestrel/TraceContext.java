package io.kestrel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

import io.kestrel.http.HttpHeaderNames;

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
  private static final int TRACEPARENT_LENGTH = 55;
  private static final int MAX_TRACE_ID_LENGTH = 64;

  /** Validates and normalizes trace context identifiers. */
  public TraceContext {
    traceId = requireSafeToken(traceId, "traceId");
    spanId = requireSafeToken(spanId, "spanId");
    parentSpanId =
        (parentSpanId == null || parentSpanId.isBlank())
            ? null
            : requireSafeToken(parentSpanId, "parentSpanId");
  }

  private static String requireSafeToken(@Nullable String raw, String field) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException(field + " must not be null or blank");
    }
    String trimmed = raw.trim();
    if (!isSafeTraceToken(trimmed)) {
      throw new IllegalArgumentException(
          field + " contains invalid characters or exceeds 64 chars");
    }
    return trimmed;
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
    return new TraceContext(generateTraceId(), generateSpanId(), null);
  }

  /**
   * Parses a W3C {@code traceparent} header ({@code <ver>-<traceId>-<parentId>-<flags>}).
   *
   * @param header The raw {@code traceparent} header value.
   * @return A {@link TraceContext} with a fresh child span ID, or empty if malformed.
   */
  public static Optional<TraceContext> fromTraceparent(@Nullable String header) {
    if (header == null) {
      return Optional.empty();
    }
    int start = 0;
    int end = header.length();
    while (start < end && header.charAt(start) <= ' ') {
      start++;
    }
    while (end > start && header.charAt(end - 1) <= ' ') {
      end--;
    }
    if (!isValidTraceparentSlice(header, start, end)) {
      return Optional.empty();
    }
    String parsedTraceId = header.substring(start + 3, start + 35).toLowerCase(Locale.ROOT);
    String parsedParentId = header.substring(start + 36, start + 52).toLowerCase(Locale.ROOT);
    return Optional.of(new TraceContext(parsedTraceId, generateSpanId(), parsedParentId));
  }

  private static boolean isValidTraceparentSlice(String header, int start, int end) {
    if (end - start != TRACEPARENT_LENGTH
        || header.charAt(start + 2) != '-'
        || header.charAt(start + 35) != '-'
        || header.charAt(start + 52) != '-') {
      return false;
    }
    boolean invalidVersion =
        Character.toLowerCase(header.charAt(start)) == 'f'
            && Character.toLowerCase(header.charAt(start + 1)) == 'f';
    return !invalidVersion
        && isValidHexRange(header, start, start + 2)
        && isValidNonZeroHexRange(header, start + 3, start + 35)
        && isValidNonZeroHexRange(header, start + 36, start + 52)
        && isValidHexRange(header, start + 53, start + 55);
  }

  /**
   * Creates a {@link TraceContext} from a custom trace ID header (e.g., {@code X-Trace-Id}).
   *
   * @param header The raw trace ID header value.
   * @return A {@link TraceContext} preserving the trace ID with a fresh span ID, or empty if blank.
   */
  public static Optional<TraceContext> fromTraceId(@Nullable String header) {
    if (header == null || header.isBlank()) {
      return Optional.empty();
    }
    String trimmed = header.trim();
    if (!isSafeTraceToken(trimmed)) {
      return Optional.empty();
    }
    return Optional.of(new TraceContext(trimmed, generateSpanId(), null));
  }

  /**
   * Resolves a {@link TraceContext} from inbound headers using W3C {@code traceparent} first, then
   * {@code X-Trace-Id}, and otherwise generates a fresh root context.
   */
  public static TraceContext fromHeaders(Function<String, @Nullable String> headerLookup) {
    Objects.requireNonNull(headerLookup, "headerLookup must not be null");
    String traceparent = headerLookup.apply(HttpHeaderNames.TRACEPARENT);
    if (traceparent != null) {
      Optional<TraceContext> parsed = fromTraceparent(traceparent);
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    String traceIdHeader = headerLookup.apply(HttpHeaderNames.X_TRACE_ID);
    if (traceIdHeader != null) {
      Optional<TraceContext> parsed = fromTraceId(traceIdHeader);
      if (parsed.isPresent()) {
        return parsed.get();
      }
    }
    return create();
  }

  /**
   * Injects {@code traceparent} from {@link #current()} using {@code setHeader} if a trace context
   * is bound and {@code hasHeader} does not already report {@code traceparent}.
   */
  public static void injectIfPresent(
      Predicate<String> hasHeader, BiConsumer<String, String> setHeader) {
    Objects.requireNonNull(hasHeader, "hasHeader must not be null");
    Objects.requireNonNull(setHeader, "setHeader must not be null");
    if (CURRENT.isBound() && !hasHeader.test(HttpHeaderNames.TRACEPARENT)) {
      setHeader.accept(HttpHeaderNames.TRACEPARENT, CURRENT.get().toTraceparent());
    }
  }

  /** Formats this context as a sampled W3C {@code traceparent} header value. */
  public String toTraceparent() {
    String w3cTraceId =
        traceId.length() == 32 && isValidNonZeroHexRange(traceId, 0, 32)
            ? traceId.toLowerCase(Locale.ROOT)
            : deriveDeterministicHex(traceId, 32);
    String w3cSpanId =
        spanId.length() == 16 && isValidNonZeroHexRange(spanId, 0, 16)
            ? spanId.toLowerCase(Locale.ROOT)
            : deriveDeterministicHex(spanId, 16);
    return "00-" + w3cTraceId + "-" + w3cSpanId + "-01";
  }

  private static String deriveDeterministicHex(String input, int hexLength) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
      String hex = HEX.formatHex(digest).substring(0, hexLength);
      if (isValidNonZeroHexRange(hex, 0, hexLength)) {
        return hex;
      }
      return "0".repeat(hexLength - 1) + "1";
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static boolean isSafeTraceToken(String value) {
    int len = value.length();
    if (len == 0 || len > MAX_TRACE_ID_LENGTH) {
      return false;
    }
    for (int i = 0; i < len; i++) {
      if (!isSafeTraceChar(value.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isSafeTraceChar(char c) {
    return (c >= 'a' && c <= 'z')
        || (c >= 'A' && c <= 'Z')
        || (c >= '0' && c <= '9')
        || c == '.'
        || c == '_'
        || c == '-';
  }

  /** Returns an immutable structured log context map for this trace context. */
  public Map<String, String> toLogContext() {
    if (parentSpanId == null) {
      return Map.of("traceId", traceId, "spanId", spanId);
    }
    return Map.of("traceId", traceId, "spanId", spanId, "parentSpanId", parentSpanId);
  }

  /** Executes {@code action} with this {@link TraceContext} bound to {@link #CURRENT}. */
  public void run(Runnable action) {
    ScopedValue.where(CURRENT, this).run(action);
  }

  /** Executes {@code op} with this {@link TraceContext} bound to {@link #CURRENT}. */
  public <R, X extends Throwable> R call(ScopedValue.CallableOp<? extends R, X> op) throws X {
    return ScopedValue.where(CURRENT, this).call(op);
  }

  private static String generateTraceId() {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    long high = random.nextLong();
    long low = random.nextLong();
    while (high == 0L && low == 0L) {
      high = random.nextLong();
      low = random.nextLong();
    }
    return HEX.toHexDigits(high) + HEX.toHexDigits(low);
  }

  private static String generateSpanId() {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    long id = random.nextLong();
    while (id == 0L) {
      id = random.nextLong();
    }
    return HEX.toHexDigits(id);
  }

  private static boolean isValidNonZeroHexRange(String value, int start, int end) {
    if (!isValidHexRange(value, start, end)) {
      return false;
    }
    for (int i = start; i < end; i++) {
      if (value.charAt(i) != '0') {
        return true;
      }
    }
    return false;
  }

  private static boolean isValidHexRange(String value, int start, int end) {
    for (int i = start; i < end; i++) {
      char c = value.charAt(i);
      boolean isHex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
      if (!isHex) {
        return false;
      }
    }
    return true;
  }
}
