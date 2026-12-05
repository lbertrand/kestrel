package io.kestrel.websocket;

import java.util.function.UnaryOperator;

/**
 * Intercepts an incoming WebSocket HTTP upgrade handshake before the connection is accepted.
 *
 * <p>Throwing a {@link RuntimeException} rejects the WebSocket upgrade. Returning a {@link
 * UnaryOperator} allows wrapping each lifecycle callback execution (for example, binding a {@code
 * ScopedValue}).
 */
@FunctionalInterface
public interface WebSocketUpgradeHandler {

  /**
   * Inspects the upgrade {@code handshake} and returns a callback wrapper applied to all lifecycle
   * events for this session.
   *
   * @param handshake Immutable handshake metadata.
   * @return Wrapper applied to lifecycle callback {@link Runnable}s.
   */
  UnaryOperator<Runnable> onUpgrade(WebSocketHandshake handshake);

  /** Returns a pass-through {@link WebSocketUpgradeHandler} that accepts all upgrades. */
  static WebSocketUpgradeHandler passThrough() {
    return handshake -> UnaryOperator.identity();
  }
}
