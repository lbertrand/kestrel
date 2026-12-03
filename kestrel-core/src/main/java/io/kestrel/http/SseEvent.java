package io.kestrel.http;

import java.time.Duration;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable Server-Sent Event (SSE) frame payload.
 *
 * @param id Optional event identifier ({@code id:}).
 * @param event Optional event type name ({@code event:}).
 * @param data Event payload text (newlines are automatically split across {@code data:} lines).
 * @param retry Optional client reconnection delay ({@code retry:}).
 */
public record SseEvent(
    @Nullable String id, @Nullable String event, String data, @Nullable Duration retry) {

  /** Compact constructor validating SSE header fields and retry duration. */
  public SseEvent {
    Objects.requireNonNull(data, "data must not be null");
    validateSingleLine(id, "id");
    validateSingleLine(event, "event");
    if (retry != null && retry.isNegative()) {
      throw new IllegalArgumentException("retry must not be negative: " + retry);
    }
  }

  /** Creates a plain data-only {@link SseEvent}. */
  public static SseEvent data(String data) {
    return new SseEvent(null, null, data, null);
  }

  /** Creates a named {@link SseEvent} with the given {@code event} type and {@code data}. */
  public static SseEvent of(String event, String data) {
    return new SseEvent(null, event, data, null);
  }

  /** Starts a {@link Builder} for constructing an {@link SseEvent} with optional metadata. */
  public static Builder builder(String data) {
    return new Builder(data);
  }

  String formatFrame() {
    StringBuilder sb = new StringBuilder(data.length() + 32);
    if (id != null) {
      sb.append("id: ").append(id).append('\n');
    }
    if (event != null) {
      sb.append("event: ").append(event).append('\n');
    }
    if (retry != null) {
      sb.append("retry: ").append(retry.toMillis()).append('\n');
    }
    String normalized = data.replace("\r\n", "\n").replace('\r', '\n');
    int start = 0;
    while (true) {
      int nl = normalized.indexOf('\n', start);
      if (nl < 0) {
        sb.append("data: ").append(normalized, start, normalized.length()).append('\n');
        break;
      }
      sb.append("data: ").append(normalized, start, nl).append('\n');
      start = nl + 1;
    }
    sb.append('\n');
    return sb.toString();
  }

  private static void validateSingleLine(@Nullable String value, String fieldName) {
    if (value != null && (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0)) {
      throw new IllegalArgumentException(fieldName + " must not contain line breaks");
    }
  }

  /** Fluent builder for {@link SseEvent}. */
  public static final class Builder {

    private final String data;
    private @Nullable String id;
    private @Nullable String event;
    private @Nullable Duration retry;

    private Builder(String data) {
      this.data = Objects.requireNonNull(data, "data must not be null");
    }

    /** Sets the optional {@code id:} field. */
    public Builder id(@Nullable String id) {
      this.id = id;
      return this;
    }

    /** Sets the optional {@code event:} field. */
    public Builder event(@Nullable String event) {
      this.event = event;
      return this;
    }

    /** Sets the optional {@code retry:} duration. */
    public Builder retry(@Nullable Duration retry) {
      this.retry = retry;
      return this;
    }

    /** Builds the immutable {@link SseEvent}. */
    public SseEvent build() {
      return new SseEvent(id, event, data, retry);
    }
  }
}
