package io.kestrel.websocket;

/**
 * Lifecycle callback contract for WebSocket endpoints.
 *
 * <p>Every callback executes on a virtual thread with {@link io.kestrel.TraceContext} bound via
 * Java 25 {@link ScopedValue}.
 */
public interface WebSocketEndpoint {

  /** Invoked when a WebSocket connection is established. */
  default void onOpen(WebSocketSession session) {}

  /** Invoked when a complete UTF-8 text message is received. */
  default void onText(WebSocketSession session, String message) {}

  /** Invoked when a complete binary message is received. */
  default void onBinary(WebSocketSession session, byte[] message) {}

  /** Invoked when the WebSocket connection is closed. */
  default void onClose(WebSocketSession session, WebSocketCloseReason reason) {}

  /** Invoked when an uncaught error occurs during session processing. */
  default void onError(WebSocketSession session, Throwable error) {}
}
