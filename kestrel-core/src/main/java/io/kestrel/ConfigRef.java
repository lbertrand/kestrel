package io.kestrel;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Thread-safe reference to a dynamically refreshed typed configuration object.
 *
 * <p>Calling {@link #get()} reads the latest valid snapshot without parsing or reflection overhead,
 * while {@link #onUpdate(Consumer)} notifies listeners only when a configuration reload changes the
 * bound value.
 *
 * @param <T> The bound configuration type.
 */
public interface ConfigRef<T> extends Supplier<T>, AutoCloseable {

  /**
   * Returns the current valid configuration snapshot.
   *
   * @return The latest bound configuration value.
   */
  @Override
  T get();

  /**
   * Registers a listener invoked whenever an external configuration refresh changes the bound
   * value.
   *
   * @param listener Callback receiving the newly bound configuration value.
   * @return A {@link Config.Subscription} handle to unregister the listener.
   */
  default Config.Subscription onUpdate(Consumer<T> listener) {
    Objects.requireNonNull(listener, "listener must not be null");
    return () -> {};
  }

  /** Releases any underlying change subscriptions held by this reference. */
  @Override
  default void close() {}

  /**
   * Creates an immutable static {@link ConfigRef} wrapping the given non-null value.
   *
   * @param value The constant configuration value.
   * @param <T> The configuration value type.
   * @return A static {@link ConfigRef} always returning {@code value}.
   */
  static <T> ConfigRef<T> of(T value) {
    Objects.requireNonNull(value, "value must not be null");
    return () -> value;
  }
}
