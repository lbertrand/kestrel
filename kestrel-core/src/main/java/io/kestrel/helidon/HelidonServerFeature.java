package io.kestrel.helidon;

import io.kestrel.ServerFeature;

import io.helidon.webserver.WebServerConfig;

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

  /**
   * Configures the {@link WebServerConfig.Builder} before server startup. By default, registers
   * {@link #helidonFeature()}.
   *
   * @param builder The Helidon WebServerConfig builder.
   */
  default void configureServer(WebServerConfig.Builder builder) {
    builder.addFeature(helidonFeature());
  }
}
