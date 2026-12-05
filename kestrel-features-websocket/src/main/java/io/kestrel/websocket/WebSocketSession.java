package io.kestrel.websocket;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

import io.kestrel.media.MediaWriter;

/**
 * Library-agnostic facade representing an active full-duplex WebSocket connection.
 *
 * <p>Implementations are thread-safe and virtual-thread friendly.
 */
public interface WebSocketSession {

  /** Returns the unique session identifier. */
  String id();

  /** Returns the matched request path. */
  String path();

  /** Returns the path parameter for {@code name}, if present. */
  Optional<String> pathParam(String name);

  /** Returns the handshake HTTP header for {@code name} (case-insensitive), if present. */
  Optional<String> header(String name);

  /** Returns the handshake query parameter for {@code name}, if present. */
  Optional<String> queryParam(String name);

  /** Returns the W3C trace identifier bound to this session. */
  String traceId();

  /** Returns {@code true} while the session remains open. */
  boolean isOpen();

  /** Sends a UTF-8 text message. */
  void sendText(String text);

  /** Sends a binary message. */
  void sendBinary(byte[] bytes);

  /**
   * Serializes {@code payload} using {@code writer} and sends it as a text message without runtime
   * reflection.
   */
  default <T> void send(T payload, MediaWriter<T> writer) {
    Objects.requireNonNull(payload, "payload must not be null");
    Objects.requireNonNull(writer, "writer must not be null");
    ByteArrayOutputStream out = new ByteArrayOutputStream(128);
    writer.write(payload, out);
    sendText(out.toString(StandardCharsets.UTF_8));
  }

  /** Closes the session with {@link WebSocketCloseReason#NORMAL_CLOSURE}. */
  default void close() {
    close(WebSocketCloseReason.NORMAL_CLOSURE, "");
  }

  /** Closes the session with the given RFC 6455 status {@code code} and {@code reason}. */
  void close(int code, String reason);
}
