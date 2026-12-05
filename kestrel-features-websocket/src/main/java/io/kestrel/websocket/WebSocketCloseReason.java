package io.kestrel.websocket;

import org.jspecify.annotations.Nullable;

/**
 * Immutable WebSocket close status code and reason passed to {@link
 * WebSocketEndpoint#onClose(WebSocketSession, WebSocketCloseReason)}.
 *
 * @param code RFC 6455 close status code ({@code 1000..4999}).
 * @param reason Optional close reason string (never {@code null}).
 */
public record WebSocketCloseReason(int code, @Nullable String reason) {

  /** RFC 6455 normal closure ({@code 1000}). */
  public static final int NORMAL_CLOSURE = 1000;

  /** RFC 6455 going away / idle closure ({@code 1001}). */
  public static final int GOING_AWAY = 1001;

  /** RFC 6455 protocol error ({@code 1002}). */
  public static final int PROTOCOL_ERROR = 1002;

  /** RFC 6455 message too big ({@code 1009}). */
  public static final int MESSAGE_TOO_BIG = 1009;

  /** RFC 6455 internal server error ({@code 1011}). */
  public static final int INTERNAL_ERROR = 1011;

  /** Validates close status code bounds and normalizes {@code reason}. */
  public WebSocketCloseReason {
    if (code < NORMAL_CLOSURE || code > 4999) {
      throw new IllegalArgumentException(
          "WebSocket close code must be between 1000 and 4999, got: " + code);
    }
    reason = reason == null ? "" : reason;
  }

  /** Returns a {@link WebSocketCloseReason} with {@link #NORMAL_CLOSURE} and empty reason. */
  public static WebSocketCloseReason normal() {
    return new WebSocketCloseReason(NORMAL_CLOSURE, "");
  }
}
