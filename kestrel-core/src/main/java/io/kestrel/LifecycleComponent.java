package io.kestrel;

import java.time.Duration;

/**
 * A component that has a lifecycle managed by the Kestrel server. Implementations of this interface
 * can be registered with the server to be started and stopped along with the server itself (e.g., a
 * database connection pool).
 */
public interface LifecycleComponent {

  /** Starts the component. This is called before the web server starts accepting requests. */
  void start();

  /**
   * Stops the component gracefully within the given timeout. This is called after the web server
   * has initiated its shutdown.
   *
   * @param timeout The maximum duration to wait for shutdown.
   */
  void stop(Duration timeout);
}
