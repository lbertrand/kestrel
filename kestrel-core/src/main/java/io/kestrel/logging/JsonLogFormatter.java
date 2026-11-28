package io.kestrel.logging;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Objects;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/**
 * Zero-reflection, {@link ThreadLocal}-free {@link Formatter} that emits single-line JSON log
 * records enriched with {@link TraceContext#currentTraceId()}.
 */
public final class JsonLogFormatter extends Formatter {

  private static final String HEX_DIGITS = "0123456789abcdef";

  private final boolean includeEmptyTraceId;

  /** Creates a formatter that omits {@code traceId} when no {@link TraceContext} is bound. */
  public JsonLogFormatter() {
    this(false);
  }

  /**
   * Creates a formatter with explicit control over empty {@code traceId} emission.
   *
   * @param includeEmptyTraceId Whether to emit {@code "traceId":"none"} when unbound.
   */
  public JsonLogFormatter(boolean includeEmptyTraceId) {
    this.includeEmptyTraceId = includeEmptyTraceId;
  }

  /**
   * Returns whether {@code "traceId":"none"} is included when no {@link TraceContext} is bound.
   *
   * @return {@code true} if empty trace IDs are emitted.
   */
  public boolean includeEmptyTraceId() {
    return includeEmptyTraceId;
  }

  @Override
  public String format(LogRecord record) {
    Objects.requireNonNull(record, "record must not be null");
    StringBuilder sb = new StringBuilder(256);
    sb.append('{');
    appendField(sb, "ts", record.getInstant().toString());
    sb.append(',');
    appendField(sb, "level", mapLevel(record.getLevel()));
    sb.append(',');
    String loggerName = record.getLoggerName();
    appendField(sb, "logger", loggerName != null ? loggerName : "");
    sb.append(',');
    appendField(sb, "thread", resolveThreadName());

    String traceId = TraceContext.currentTraceId();
    if (includeEmptyTraceId || !TraceContext.NONE.equals(traceId)) {
      sb.append(',');
      appendField(sb, "traceId", traceId);
    }

    sb.append(',');
    appendField(sb, "msg", formatMessageSafely(record));

    Throwable thrown = record.getThrown();
    if (thrown != null) {
      appendThrowableFields(sb, thrown);
    }
    sb.append("}\n");
    return sb.toString();
  }

  private void appendThrowableFields(StringBuilder sb, Throwable thrown) {
    sb.append(',');
    String message = thrown.getMessage();
    String summary =
        message != null
            ? thrown.getClass().getName() + ": " + message
            : thrown.getClass().getName();
    appendField(sb, "error", summary);
    sb.append(',');
    StringWriter sw = new StringWriter(256);
    try (PrintWriter pw = new PrintWriter(sw)) {
      thrown.printStackTrace(pw);
    }
    appendField(sb, "stack", sw.toString());
  }

  private String formatMessageSafely(LogRecord record) {
    String raw = record.getMessage();
    if (raw == null) {
      return "";
    }
    try {
      String formatted = super.formatMessage(record);
      return formatted != null ? formatted : raw;
    } catch (IllegalArgumentException ignored) {
      return raw;
    }
  }

  private static String resolveThreadName() {
    Thread current = Thread.currentThread();
    String name = current.getName();
    if (!name.isEmpty()) {
      return name;
    }
    return current.isVirtual() ? "virtual-" + current.threadId() : "thread-" + current.threadId();
  }

  private static String mapLevel(@Nullable Level level) {
    if (level == null) {
      return "INFO";
    }
    int value = level.intValue();
    if (value >= Level.SEVERE.intValue()) {
      return "ERROR";
    }
    if (value >= Level.WARNING.intValue()) {
      return "WARN";
    }
    if (value >= Level.INFO.intValue()) {
      return "INFO";
    }
    if (value >= Level.FINE.intValue()) {
      return "DEBUG";
    }
    if (value >= Level.FINEST.intValue()) {
      return "TRACE";
    }
    return level.getName();
  }

  private static void appendField(StringBuilder sb, String key, String value) {
    appendJsonString(sb, key);
    sb.append(':');
    appendJsonString(sb, value);
  }

  static void appendJsonString(StringBuilder sb, String value) {
    sb.append('"');
    for (int i = 0; i < value.length(); i++) {
      appendEscapedChar(sb, value.charAt(i));
    }
    sb.append('"');
  }

  private static void appendEscapedChar(StringBuilder sb, char c) {
    switch (c) {
      case '"' -> sb.append("\\\"");
      case '\\' -> sb.append("\\\\");
      case '\b' -> sb.append("\\b");
      case '\f' -> sb.append("\\f");
      case '\n' -> sb.append("\\n");
      case '\r' -> sb.append("\\r");
      case '\t' -> sb.append("\\t");
      default -> {
        if (c < 0x20) {
          sb.append("\\u00")
              .append(HEX_DIGITS.charAt((c >> 4) & 0xF))
              .append(HEX_DIGITS.charAt(c & 0xF));
        } else {
          sb.append(c);
        }
      }
    }
  }
}
