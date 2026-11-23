package io.kestrel;

import java.time.Duration;
import java.util.Objects;

/**
 * A component that has a lifecycle managed by the Kestrel server. Implementations of this interface
 * can be registered with the server to be started and stopped along with the server itself (e.g., a
 * database connection pool).
 */
public interface LifecycleComponent {

  /**
   * Adapts an {@link AutoCloseable} resource into a {@link LifecycleComponent} that closes the
   * resource when the server stops.
   *
   * @param closeable The closeable resource to manage.
   * @return A {@link LifecycleComponent} closing {@code closeable} on {@link #stop(Duration)}.
   */
  static LifecycleComponent fromCloseable(AutoCloseable closeable) {
    Objects.requireNonNull(closeable, "closeable must not be null");
    return new LifecycleComponent() {
      @Override
      public void start() {}

      @Override
      public void stop(Duration timeout) {
        try {
          closeable.close();
        } catch (Exception e) {
          throw new RuntimeException("Failed to close lifecycle resource", e);
        }
      }
    };
  }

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
