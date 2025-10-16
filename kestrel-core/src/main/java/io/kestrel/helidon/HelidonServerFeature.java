package io.kestrel.helidon;

import io.kestrel.ServerFeature;

/**
 * Represents a server-level feature specific to the Helidon implementation. Features implementing
 * this interface can provide a Helidon-native ServerFeature to be registered with the underlying
 * Helidon WebServer.
 */
public interface HelidonServerFeature extends ServerFeature {

  /**
   * Provides the underlying Helidon ServerFeature to be registered with the application.
   *
   * @return The Helidon ServerFeature instance.
   */
  io.helidon.webserver.spi.ServerFeature helidonFeature();
}
