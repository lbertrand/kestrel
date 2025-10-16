package io.kestrel;

import java.util.ServiceLoader;

/**
 * The main interface for a Kestrel server instance. It defines the lifecycle methods for starting
 * and stopping the server.
 */
public interface Kestrel {

  /** Starts the Kestrel server on the configured port. */
  void start();

  /**
   * Starts the Kestrel server on the specified port, overriding any other configuration.
   *
   * @param port The port to start the server on.
   */
  void start(int port);

  /** Stops the Kestrel server gracefully. */
  void stop();

  /**
   * Gets the actual port the server is running on. This is useful when the server is started on
   * port 0 to get the dynamically assigned port.
   *
   * @return The actual port.
   */
  int actualPort();

  /**
   * Creates a new KestrelBuilder instance.
   *
   * <p>This factory method uses {@link ServiceLoader} to find an implementation of {@link
   * KestrelBuilder}. It requires a `KestrelBuilder` implementation to be available on the
   * classpath.
   *
   * @return A new KestrelBuilder instance.
   * @throws IllegalStateException if no KestrelBuilder implementation is found.
   */
  static KestrelBuilder create() {
    return ServiceLoader.load(KestrelBuilder.class)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("No KestrelBuilder implementation found."));
  }
}
